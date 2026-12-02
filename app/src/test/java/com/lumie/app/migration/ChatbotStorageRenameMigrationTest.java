package com.lumie.app.migration;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@Testcontainers
class ChatbotStorageRenameMigrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18-alpine")
            .withUsername("postgres");

    @Test
    void existingConversationsTurnsOutboxAndSchedulesSurviveTheRenameWithTenantIsolation() throws SQLException {
        try (var admin = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            execute(admin, """
                    CREATE ROLE lumie_app NOSUPERUSER NOBYPASSRLS;
                    GRANT USAGE ON SCHEMA public TO lumie_app;
                    ALTER DEFAULT PRIVILEGES IN SCHEMA public
                        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO lumie_app;
                    """);
            migrate("158");
            execute(admin, """
                    INSERT INTO tenants (id, slug, name, status, plan_id) VALUES
                        (95001, 'chatbot-storage-a', 'Test A', 'ACTIVE', 'BASIC'),
                        (95002, 'chatbot-storage-b', 'Test B', 'ACTIVE', 'BASIC');
                    INSERT INTO academy_assistant_conversations
                        (id, tenant_id, owner_id, creation_key, expires_at, context_version, context_json)
                        VALUES (95011, 95001, 42, 'create-test', now() + interval '1 day', 2, '{"testState":true}');
                    INSERT INTO academy_assistant_turns
                        (id, tenant_id, conversation_id, owner_id, idempotency_key, request_fingerprint,
                         request_text, status, deadline_at, response_json)
                        VALUES (95021, 95001, 95011, 42, 'turn-test', repeat('a', 64), 'test message',
                            'COMPLETED', now(), '{"text":"test answer"}');
                    INSERT INTO academy_assistant_outbox (tenant_id, turn_id, event_id, generation, payload)
                        VALUES (95001, 95021, gen_random_uuid(), 1, '{"testEvent":true}');
                    INSERT INTO academy_assistant_schedules
                        (tenant_id, conversation_id, owner_id, request_key, day_of_week, minute_of_day,
                         reminder_text, next_run_at)
                        VALUES (95001, 95011, 42, 'reminder-test', 1, 540, 'test reminder', now());
                    """);
            migrate("159");

            admin.setAutoCommit(false);
            execute(admin, "SET LOCAL ROLE lumie_app");
            execute(admin, "SELECT set_config('app.tenant_id', '95001', true)");
            assertThat(readValues(admin)).containsExactly("true", "test answer", "true", "test reminder");
            execute(admin, "SELECT set_config('app.tenant_id', '95002', true)");
            assertThat(readValues(admin)).isEmpty();
            admin.rollback();
        }
    }

    private static void migrate(String version) {
        var config = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration/public").baselineOnMigrate(true).baselineVersion("0")
                .target(version);
        config.getConfigurationExtension(PostgreSQLConfigurationExtension.class).setTransactionalLock(false);
        config.load().migrate();
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> readValues(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("""
                     SELECT slot, value FROM (
                         SELECT 1 AS slot, context_json->>'testState' AS value FROM chatbot_conversations
                         UNION ALL SELECT 2, response_json->>'text' FROM chatbot_turns
                         UNION ALL SELECT 3, payload->>'testEvent' FROM chatbot_outbox
                         UNION ALL SELECT 4, reminder_text FROM chatbot_schedules
                     ) stored ORDER BY slot
                     """)) {
            var values = new ArrayList<String>();
            while (rows.next()) {
                values.add(rows.getString("value"));
            }
            return values;
        }
    }
}
