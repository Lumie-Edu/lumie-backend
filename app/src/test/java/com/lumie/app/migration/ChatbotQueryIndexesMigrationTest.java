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
class ChatbotQueryIndexesMigrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18-alpine")
            .withUsername("postgres");

    @Test
    void updatesPopulatedStorageAndPreservesTenantScopedQueryResults() throws SQLException {
        try (var admin = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            execute(admin, """
                    CREATE ROLE lumie_app NOSUPERUSER NOBYPASSRLS;
                    GRANT USAGE ON SCHEMA public TO lumie_app;
                    ALTER DEFAULT PRIVILEGES IN SCHEMA public
                        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO lumie_app;
                    """);
            migrate("159");
            execute(admin, """
                    INSERT INTO tenants (id, slug, name, status, plan_id) VALUES
                        (95101, 'chatbot-index-a', 'Test A', 'ACTIVE', 'BASIC'),
                        (95102, 'chatbot-index-b', 'Test B', 'ACTIVE', 'BASIC');
                    INSERT INTO chatbot_conversations (id, tenant_id, owner_id, creation_key, expires_at)
                        VALUES (95111, 95101, 42, 'test-a', now() + interval '1 day'),
                               (95112, 95102, 42, 'test-b', now() + interval '1 day');
                    INSERT INTO chatbot_turns
                        (id, tenant_id, conversation_id, owner_id, idempotency_key, request_fingerprint,
                         request_text, status, deadline_at, origin, created_at)
                    SELECT id, tenant_id, conversation_id, 42, 'turn-' || id, repeat('a', 64),
                        'test message', 'COMPLETED', now(), origin, created_at
                    FROM (VALUES
                        (95121, 95101, 95111, 'USER', timestamptz '2026-12-02 10:00:01+00'),
                        (95122, 95101, 95111, 'USER', timestamptz '2026-12-02 10:00:01+00'),
                        (95123, 95101, 95111, 'SCHEDULE_DELIVERY', timestamptz '2026-12-02 10:00:02+00'),
                        (95124, 95101, 95111, 'USER', timestamptz '2026-12-02 09:59:00+00'),
                        (95125, 95102, 95112, 'USER', timestamptz '2026-12-02 10:00:03+00')
                    ) AS fixture(id, tenant_id, conversation_id, origin, created_at);
                    """);

            var before = queriesAsTenant(admin);
            assertThat(before.recent()).containsExactly(2L);
            assertThat(before.history()).containsExactly(95123L, 95122L, 95121L, 95124L);

            migrate("160");

            assertThat(validIndexes(admin)).containsExactlyInAnyOrder(
                    "idx_chatbot_turn_owner_recent", "idx_chatbot_turn_conversation_history");
            assertThat(queriesAsTenant(admin)).isEqualTo(before);
        }
    }

    private record Queries(List<Long> recent, List<Long> history) {}

    private static Queries queriesAsTenant(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try {
            execute(connection, "SET LOCAL ROLE lumie_app");
            execute(connection, "SELECT set_config('app.tenant_id', '95101', true)");
            return new Queries(readLongs(connection, """
                    SELECT count(id) FROM chatbot_turns
                    WHERE owner_id = 42 AND created_at > timestamptz '2026-12-02 10:00:00+00'
                        AND origin <> 'SCHEDULE_DELIVERY'
                    """), readLongs(connection, """
                    SELECT id FROM chatbot_turns WHERE conversation_id = 95111
                    ORDER BY created_at DESC, id DESC LIMIT 20
                    """));
        } finally {
            connection.rollback();
            connection.setAutoCommit(true);
        }
    }

    private static List<String> validIndexes(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("""
                     SELECT idx.relname FROM pg_index i
                     JOIN pg_class idx ON idx.oid = i.indexrelid
                     WHERE i.indrelid = 'public.chatbot_turns'::regclass AND i.indisready AND i.indisvalid
                       AND idx.relname IN ('idx_chatbot_turn_owner_recent', 'idx_chatbot_turn_conversation_history')
                     """)) {
            var names = new ArrayList<String>();
            while (rows.next()) names.add(rows.getString(1));
            return names;
        }
    }

    private static List<Long> readLongs(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            var result = new ArrayList<Long>();
            while (rows.next()) result.add(rows.getLong(1));
            return result;
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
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
}
