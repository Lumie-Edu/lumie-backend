package com.lumie.app.assistant.semantic;

import static org.assertj.core.api.Assertions.assertThat;

import com.lumie.auth.api.AuthService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.Withdrawal;
import com.lumie.student.application.service.StudentCommandService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@Tag("integration")
class StudentWithdrawalHistoryDatabaseTest extends SemanticApiTestBase {
    private final StudentCommandService commands;
    private final StudentService students;
    private final AuthService accounts;

    @Autowired
    StudentWithdrawalHistoryDatabaseTest(StudentCommandService commands, StudentService students, AuthService accounts) {
        this.commands = commands;
        this.students = students;
        this.accounts = accounts;
    }

    @Test
    void recordsOnlyCommittedWithdrawalsAndReadsTenantScopedNames() throws Exception {
        try (var admin = DATABASE.adminConnection(); var sql = admin.createStatement()) {
            sql.execute("""
                    INSERT INTO users(id, user_login_id, password_hash, name, role, status, tenant_id)
                    SELECT id, 'withdrawal_history_' || id, 'fixture-only', 'History fixture ' || id,
                           'STUDENT', 'ACTIVE', CASE WHEN id = 928005 THEN 910002 ELSE 910001 END
                    FROM generate_series(928001,928005) AS id;
                    INSERT INTO students(id,user_id,user_login_id,is_active,tenant_id)
                    SELECT id-2000,id,user_login_id,id<>928003,tenant_id
                    FROM users WHERE id BETWEEN 928001 AND 928005;
                    """);
        }

        try {
            var before = Instant.now().minusSeconds(1);
            assertThat(inTenant(false, () -> students.findAssistantWithdrawals(before, Instant.now(), 20).events()))
                    .noneMatch(row -> row.studentId() == 926003L);
            inTenant(false, () -> {
                commands.deactivateStudent(926001L);
                commands.deactivateStudent(926001L);
                commands.batchDeactivate(List.of(926002L, 926003L));
                return null;
            });
            try (var connection = DATABASE.applicationConnection(910001L); var sql = connection.createStatement()) {
                sql.executeUpdate("UPDATE students SET is_active=false WHERE id=926004");
                connection.rollback();
            }
            try (var connection = DATABASE.applicationConnection(910001L); var sql = connection.createStatement()) {
                sql.executeUpdate("UPDATE students SET is_active=true WHERE id=926001");
                sql.executeUpdate("UPDATE students SET updated_at='2020-01-01T00:00:00Z' WHERE id=926002");
                connection.commit();
            }
            inTenant(false, () -> {
                commands.deactivateStudent(926001L);
                return null;
            });
            inTenant(true, () -> {
                commands.deactivateStudent(926005L);
                return null;
            });

            var after = Instant.now();
            var own = inTenant(false, () -> students.findAssistantWithdrawals(before, after, 20)).events();
            assertThat(own).extracting(Withdrawal::studentId).containsExactly(926001L, 926002L, 926001L);
            assertThat(own).extracting(Withdrawal::withdrawnAt)
                    .allSatisfy(at -> assertThat(at).isBetween(before, after));
            assertThat(own.getFirst().withdrawnAt()).isBefore(own.getLast().withdrawnAt());
            assertThat(inTenant(true, () -> students.findAssistantWithdrawals(before, after, 20).events()))
                    .extracting(Withdrawal::studentId).containsExactly(926005L);
            assertThat(inTenant(false, () -> accounts.getUserDisplayNames(List.of(928001L, 928002L, 928005L))))
                    .containsExactlyInAnyOrderEntriesOf(Map.of(
                            928001L, "History fixture 928001", 928002L, "History fixture 928002"));
        } finally {
            try (var admin = DATABASE.adminConnection(); var sql = admin.createStatement()) {
                sql.executeUpdate("DELETE FROM users WHERE id BETWEEN 928001 AND 928005");
            }
        }
        assertThat(inTenant(false, () -> students.findAssistantWithdrawals(Instant.EPOCH, Instant.now(), 51).events()))
                .noneMatch(event -> event.studentId() >= 926001L && event.studentId() <= 926005L);
    }

    private <T> T inTenant(boolean other, Supplier<T> action) {
        return TenantContextHolder.withinContext(other ? "semantic-b" : "semantic-a",
                other ? 910002L : 910001L, action);
    }
}
