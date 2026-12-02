package com.lumie.app.migration;

import static org.assertj.core.api.Assertions.assertThat;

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

@Tag("integration")
@Testcontainers
class AssignmentSubmissionTimelineMigrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18-alpine")
            .withUsername("postgres");

    @Test
    void seededLegacyStateAndLaterTransitionsAreCapturedWithTenantIsolation() throws SQLException {
        try (var admin = connect()) {
            execute(admin, """
                    CREATE ROLE lumie_app NOSUPERUSER NOBYPASSRLS;
                    GRANT USAGE ON SCHEMA public TO lumie_app;
                    ALTER DEFAULT PRIVILEGES IN SCHEMA public
                        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO lumie_app;
                    """);
            migrate("154");
            execute(admin, """
                    INSERT INTO tenants(id, slug, name, status, plan_id) VALUES
                        (90001, 'assignment-time-a', 'Fixture A', 'ACTIVE', 'BASIC'),
                        (90002, 'assignment-time-b', 'Fixture B', 'ACTIVE', 'BASIC');
                    INSERT INTO users(id, user_login_id, password_hash, name, role, status, tenant_id) VALUES
                        (90011, 'assignment_time_1', 'fixture-only', 'Student fixture', 'STUDENT', 'ACTIVE', 90001);
                    INSERT INTO students(id, user_id, user_login_id, is_active, tenant_id) VALUES
                        (90011, 90011, 'assignment_time_1', true, 90001);
                    INSERT INTO exams(id, name, category, grading_type, grade_scale, total_questions,
                                      correct_answers, question_scores, source, tenant_id) VALUES
                        (90021, 'Fixture Exam A', 'GRADED', 'ABSOLUTE', 'NINE_GRADE', 1,
                         '{"1":"1"}', '{"1":100}', 'ASSIGNMENT', 90001),
                        (90022, 'Fixture Exam B', 'GRADED', 'ABSOLUTE', 'NINE_GRADE', 1,
                         '{"1":"1"}', '{"1":100}', 'ASSIGNMENT', 90002);
                    INSERT INTO assignments(id, due_date, status, linked_exam_id, tenant_id) VALUES
                        (90031, now() + interval '1 day', 'ACTIVE', 90021, 90001),
                        (90032, now() + interval '1 day', 'ACTIVE', 90022, 90002);
                    INSERT INTO assignment_recipients(id, assignment_id, student_id, tenant_id) VALUES
                        (90041, 90031, 90011, 90001);
                    INSERT INTO assignment_submissions(id, assignment_id, student_id, recipient_id, status, tenant_id) VALUES
                        (90051, 90031, 90011, 90041, 'SUBMITTED', 90001);
                    """);
            migrate(null);

            assertThat(events(admin, 90031)).containsExactly("COVERAGE:true", "RECIPIENT:true", "SUBMITTED:true");
            assertThat(events(admin, 90032)).containsExactly("COVERAGE:true");

            try (var runtime = connect()) {
                runtime.setAutoCommit(false);
                execute(runtime, "SET LOCAL ROLE lumie_app");
                execute(runtime, "SELECT set_config('app.tenant_id', '90001', true)");
                assertThat(events(runtime, 90031)).hasSize(3);
                assertThat(events(runtime, 90032)).isEmpty();
                execute(runtime, "UPDATE assignment_submissions SET status = 'PENDING' WHERE id = 90051");
                assertThat(events(runtime, 90031)).endsWith("SUBMITTED:false");
                runtime.rollback();
            }
            assertThat(events(admin, 90031)).hasSize(3);

            execute(admin, """
                    UPDATE assignment_submissions SET status = 'PENDING' WHERE id = 90051;
                    UPDATE assignment_submissions SET feedback = 'private' WHERE id = 90051;
                    UPDATE assignment_submissions SET status = 'GRADED' WHERE id = 90051;
                    DELETE FROM assignment_submissions WHERE id = 90051;
                    DELETE FROM assignment_recipients WHERE id = 90041;
                    """);
            assertThat(events(admin, 90031)).containsExactly("COVERAGE:true", "RECIPIENT:true", "SUBMITTED:true",
                    "SUBMITTED:false", "SUBMITTED:true", "SUBMITTED:false", "RECIPIENT:false");
            execute(admin, """
                    INSERT INTO assignment_recipients(id, assignment_id, student_id, tenant_id) VALUES
                        (90041, 90031, 90011, 90001);
                    INSERT INTO assignment_submissions(id, assignment_id, student_id, recipient_id, status, tenant_id) VALUES
                        (90051, 90031, 90011, 90041, 'SUBMITTED', 90001);
                    DELETE FROM assignments WHERE id = 90031;
                    """);
            assertThat(events(admin, 90031)).isEmpty();
        }
    }

    private static void migrate(String version) {
        var config = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration/public").baselineOnMigrate(true).baselineVersion("0");
        if (version != null) {
            config.target(version);
        }
        config.getConfigurationExtension(PostgreSQLConfigurationExtension.class).setTransactionalLock(false);
        config.load().migrate();
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> events(Connection connection, long assignmentId) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT change_kind, present FROM assignment_submission_timeline
                WHERE assignment_id = ? ORDER BY event_id
                """)) {
            statement.setLong(1, assignmentId);
            var events = new ArrayList<String>();
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    events.add(rows.getString(1) + ":" + rows.getBoolean(2));
                }
            }
            return events;
        }
    }
}
