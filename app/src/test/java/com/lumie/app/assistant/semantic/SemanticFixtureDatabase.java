package com.lumie.app.assistant.semantic;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.testcontainers.containers.PostgreSQLContainer;

/** Isolated migrated database; application assertions never use the migrator role. */
final class SemanticFixtureDatabase implements AutoCloseable {
    static final long TENANT_A = 910001;
    static final long TENANT_B = 910002;
    private static final String APP_PASSWORD = "semantic-fixture-only";
    private final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18-alpine")
            .withUsername("postgres").withDatabaseName("semantic_assistant");

    SemanticFixtureDatabase() throws SQLException {
        postgres.start();
        try {
            try (var connection = adminConnection(); var statement = connection.createStatement()) {
                statement.execute("CREATE ROLE lumie_app LOGIN PASSWORD '" + APP_PASSWORD + "' NOSUPERUSER NOBYPASSRLS");
            }
            var configuration = Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration/public").baselineOnMigrate(true).baselineVersion("0");
            configuration.getConfigurationExtension(PostgreSQLConfigurationExtension.class).setTransactionalLock(false);
            configuration.load().migrate();
            try (var connection = adminConnection(); var statement = connection.createStatement()) {
                statement.execute("GRANT USAGE ON SCHEMA public TO lumie_app");
                statement.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO lumie_app");
                statement.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO lumie_app");
            }
        } catch (RuntimeException | SQLException error) {
            postgres.stop();
            throw error;
        }
    }

    Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    String jdbcUrl() { return postgres.getJdbcUrl(); }
    String applicationPassword() { return APP_PASSWORD; }

    Connection applicationConnection(Long tenantId) throws SQLException {
        Connection connection = DriverManager.getConnection(postgres.getJdbcUrl(), "lumie_app", APP_PASSWORD);
        connection.setAutoCommit(false);
        try (var statement = connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
            statement.setString(1, tenantId == null ? "" : tenantId.toString());
            statement.execute();
        }
        return connection;
    }

    void seedPeople() throws SQLException {
        String passwordHash = new BCryptPasswordEncoder().encode(APP_PASSWORD);
        try (var connection = adminConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO tenants(id,slug,name,status,plan_id) VALUES "
                    + "(910001,'semantic-a','가상 A학원','ACTIVE','BASIC'),"
                    + "(910002,'semantic-b','가상 B학원','ACTIVE','BASIC')");
            record Actor(long id, long tenant, String role, String name) {}
            var actors = List.of(new Actor(910101, TENANT_A, "OWNER", "가상 원장"),
                    new Actor(910102, TENANT_A, "MANAGER", "가상 관리자"),
                    new Actor(910103, TENANT_A, "INSTRUCTOR", "가상 강사"),
                    new Actor(910111, TENANT_A, "STUDENT", "김민준"),
                    new Actor(910112, TENANT_A, "STUDENT", "김민준"),
                    new Actor(910113, TENANT_A, "STUDENT", "이서연"),
                    new Actor(910114, TENANT_A, "STUDENT", "비활성 학생1"),
                    new Actor(910115, TENANT_A, "STUDENT", "비활성 학생2"),
                    new Actor(910201, TENANT_B, "OWNER", "가상 B원장"),
                    new Actor(910211, TENANT_B, "STUDENT", "외부 학생"));
            for (var actor : actors) {
                try (var insert = connection.prepareStatement("INSERT INTO users(id,user_login_id,password_hash,name,role,status,tenant_id) VALUES (?,?,?,?,?,'ACTIVE',?)")) {
                    insert.setLong(1, actor.id()); insert.setString(2, "semantic_" + actor.id());
                    insert.setString(3, passwordHash); insert.setString(4, actor.name());
                    insert.setString(5, actor.role()); insert.setLong(6, actor.tenant()); insert.executeUpdate();
                }
                if (actor.role().equals("STUDENT")) {
                    try (var insert = connection.prepareStatement("INSERT INTO students(id,user_id,user_login_id,is_active,tenant_id) VALUES (?,?,?,?,?)")) {
                        insert.setLong(1, actor.id()); insert.setLong(2, actor.id());
                        insert.setString(3, "semantic_" + actor.id());
                        insert.setBoolean(4, actor.id() != 910114 && actor.id() != 910115);
                        insert.setLong(5, actor.tenant()); insert.executeUpdate();
                    }
                }
            }
        }
    }

    void seedDomainData() throws SQLException, IOException {
        try (var input = getClass().getResourceAsStream("/assistant-semantic-fixture.sql")) {
            if (input == null) throw new IllegalStateException("Semantic domain fixture is missing");
            try (var connection = adminConnection(); var statement = connection.createStatement()) {
                statement.execute(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }
    @Override public void close() { postgres.stop(); }
}
