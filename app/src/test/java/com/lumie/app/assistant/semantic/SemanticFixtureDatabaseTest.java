package com.lumie.app.assistant.semantic;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Tag("integration")
@Timeout(120)
class SemanticFixtureDatabaseTest {
    @Test void migratedFixtureHasIndependentPopulationsAndRealRestrictedRole() throws Exception {
        try (var fixture = new SemanticFixtureDatabase()) {
            fixture.seedPeople();
            fixture.seedDomainData();
            try (var a = fixture.applicationConnection(SemanticFixtureDatabase.TENANT_A);
                 var b = fixture.applicationConnection(SemanticFixtureDatabase.TENANT_B);
                 var missing = fixture.applicationConnection(null)) {
                assertThat(activeCount(a)).isEqualTo(3);
                assertThat(activeCount(b)).isEqualTo(1);
                assertThat(activeCount(missing)).isZero();
                try (var statement = a.createStatement(); var result = statement.executeQuery("SELECT rolsuper,rolbypassrls FROM pg_roles WHERE rolname=current_user")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getBoolean(1)).isFalse();
                    assertThat(result.getBoolean(2)).isFalse();
                }
                try (var statement = a.createStatement(); var result = statement.executeQuery("SELECT count(*) FROM students WHERE tenant_id=910002")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isZero();
                }
                try (var statement = a.createStatement(); var result = statement.executeQuery("SELECT count(DISTINCT role) FROM users")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(4);
                }
                assertThat(scalar(a, "SELECT count(*) FROM staff WHERE is_active=true")).isEqualTo(2);
                assertThat(scalar(a, "SELECT count(*) FROM class_enrollments WHERE class_id=910301 AND status='ENROLLED' AND dropped_at IS NULL")).isEqualTo(2);
                assertThat(scalar(a, "SELECT count(DISTINCT student_id) FROM class_enrollments WHERE class_id IN (910301,910302) AND status='ENROLLED' AND dropped_at IS NULL")).isEqualTo(3);
                assertThat(scalar(a, "SELECT avg(total_score)::int FROM exam_results WHERE exam_id=910501")).isEqualTo(80);
                assertThat(scalar(a, "SELECT count(*) FROM exam_results WHERE exam_id=910502")).isZero();
                assertThat(scalar(a, "SELECT count(*) FROM assignment_recipients WHERE assignment_id=910601")).isEqualTo(4);
                assertThat(scalar(a, "SELECT count(*) FROM assignment_submissions WHERE assignment_id=910601 AND submitted_at IS NOT NULL")).isEqualTo(3);
                assertThat(scalar(a, "SELECT count(*) FROM assignment_recipients WHERE assignment_id=910602")).isZero();
                assertThat(scalar(a, "SELECT count(*) FROM exams WHERE name='진단평가 E1'")).isEqualTo(1);
                assertThat(scalar(b, "SELECT count(*) FROM exams WHERE name='진단평가 E1'")).isEqualTo(1);
                assertThat(scalar(a, "SELECT count(*) FROM exams WHERE name='정기평가'")).isEqualTo(2);
            }
        }
    }
    private int scalar(Connection connection, String sql) throws Exception {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            assertThat(result.next()).isTrue(); return result.getInt(1);
        }
    }
    private int activeCount(Connection connection) throws Exception {
        try (var statement = connection.createStatement(); var result = statement.executeQuery("SELECT count(*) FROM students WHERE is_active=true")) {
            assertThat(result.next()).isTrue(); return result.getInt(1);
        }
    }
}
