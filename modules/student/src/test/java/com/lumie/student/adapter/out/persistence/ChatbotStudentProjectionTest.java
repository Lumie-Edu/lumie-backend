package com.lumie.student.adapter.out.persistence;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.student.adapter.in.internal.StudentServiceAdapter;
import com.lumie.student.api.StudentService.ActiveStudentIdentity;
import com.lumie.student.api.StudentService.StudentAccountLink;
import com.lumie.student.api.StudentService.Withdrawal;
import com.lumie.student.domain.entity.Student;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatbotStudentProjectionTest {
    private final StudentJpaRepository repository = mock(StudentJpaRepository.class);
    private final StudentServiceAdapter adapter = new StudentServiceAdapter(new StudentPersistenceAdapter(repository, org.mockito.Mockito.mock(jakarta.persistence.EntityManager.class)));

    @Test
    void mapsActiveIdentityPagesAndReturnsNamedStudentsInIdOrder() {
        var row = identityRow();
        var page = PageRequest.of(0, 1);
        when(repository.findActiveChatbotIdentities(page)).thenReturn(List.of(row));
        when(repository.pageActiveChatbotIdentities(page)).thenReturn(new PageImpl<>(List.of(row), page, 2));
        when(repository.findActiveChatbotIdentitiesByStudentIds(List.of(11L))).thenReturn(List.of(row));
        when(repository.findActiveChatbotIdentity(11L)).thenReturn(Optional.of(row));
        var student = Student.create(21L, "synthetic-student", "학생", "01000001111", null, null, null, null);
        ReflectionTestUtils.setField(student, "id", 11L);
        var ordered = PageRequest.of(0, 1, Sort.by("id").ascending());
        when(repository.findByIsActive(true, ordered)).thenReturn(new PageImpl<>(List.of(student), ordered, 2));
        when(repository.countByIsActive(true)).thenReturn(2L);

        var identity = new ActiveStudentIdentity(11L, 21L);
        assertThat(adapter.findActiveChatbotIdentities(1)).containsExactly(identity);
        assertThat(adapter.pageActiveChatbotIdentities(0, 1).students()).containsExactly(identity);
        assertThat(adapter.pageActiveChatbotIdentities(0, 1).hasMore()).isTrue();
        assertThat(adapter.findActiveChatbotIdentitiesByStudentIds(List.of())).isEmpty();
        assertThat(adapter.findActiveChatbotIdentitiesByStudentIds(List.of(11L))).containsExactly(identity);
        assertThat(adapter.findActiveChatbotIdentity(11L)).contains(identity);
        assertThat(adapter.listActiveStudents("test", 0, 1).students().getFirst().studentName()).isEqualTo("학생");
        assertThat(adapter.countActiveStudents("test")).isEqualTo(2);
    }

    @Test
    void distinguishesAccountIdsStudentIdsAndRestrictedCohorts() {
        var accounts = List.of(21L);
        var students = List.of(11L);
        var page = PageRequest.ofSize(5);
        var row = identityRow();
        when(repository.findRegisteredAccountIds(accounts)).thenReturn(accounts);
        when(repository.findStudentIdsByAccountIds(accounts, page)).thenReturn(students);
        when(repository.findActiveStudentIdsByAccountIds(accounts, page)).thenReturn(students);
        when(repository.findAccountLinksByStudentIds(students)).thenReturn(List.of(new StudentAccountLink(11L, 21L)));
        when(repository.lockActiveStudentAccountLink(11, 21)).thenReturn(Optional.of(11L));
        when(repository.findActiveChatbotIdentitiesByAccountIds(accounts, true, students, page)).thenReturn(List.of(row));
        when(repository.findActiveChatbotIdentitiesByAccountIds(accounts, false, List.of(), page)).thenReturn(List.of(row));

        TenantContextHolder.withinContext("test", 7L, () -> {
            var identity = new ActiveStudentIdentity(11L, 21L);
            assertThat(adapter.findRegisteredAccountIds(accounts)).isEqualTo(accounts);
            assertThat(adapter.findStudentIdsByAccountIds(accounts, 5)).isEqualTo(students);
            assertThat(adapter.findActiveStudentIdsByAccountIds(accounts, 5)).isEqualTo(students);
            assertThat(adapter.findAccountLinksByStudentIds(students)).containsExactly(new StudentAccountLink(11L, 21L));
            assertThat(adapter.lockActiveStudentAccountLink(11, 21)).isTrue();
            assertThat(adapter.lockActiveStudentAccountLink(11, 999)).isFalse();
            assertThat(adapter.findActiveChatbotIdentitiesByAccountIds(accounts, students, 5)).containsExactly(identity);
            assertThat(adapter.findActiveChatbotIdentitiesByAccountIds(accounts, null, 5)).containsExactly(identity);
        });
    }

    @Test
    void emptyInputsAndInvalidBoundsDoNotQueryAnyCohort() {
        for (int[] bounds : List.of(new int[]{-1, 1}, new int[]{0, 0}, new int[]{0, 51})) {
            assertThatThrownBy(() -> adapter.listActiveStudents("test", bounds[0], bounds[1]))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> adapter.pageActiveChatbotIdentities(bounds[0], bounds[1]))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> adapter.findActiveChatbotIdentities(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> adapter.findActiveChatbotIdentities(1002)).isInstanceOf(IllegalArgumentException.class);
        TenantContextHolder.withinContext("test", 7L, () -> {
            assertThat(adapter.findRegisteredAccountIds(List.of())).isEmpty();
            assertThat(adapter.findAccountLinksByStudentIds(List.of())).isEmpty();
            assertThat(adapter.findStudentIdsByAccountIds(List.of(), 5)).isEmpty();
            assertThat(adapter.findActiveStudentIdsByAccountIds(List.of(), 5)).isEmpty();
            assertThat(adapter.findActiveChatbotIdentitiesByAccountIds(List.of(), null, 5)).isEmpty();
            assertThat(adapter.findActiveChatbotIdentitiesByAccountIds(List.of(21L), List.of(), 5)).isEmpty();
            for (int limit : List.of(0, 22)) checkAccountLookupBounds(List.of(21L), limit);
            checkAccountLookupBounds(Collections.nCopies(1001, 21L), 5);
        });
        verifyNoInteractions(repository);
    }

    private void checkAccountLookupBounds(List<Long> accounts, int limit) {
        assertThatThrownBy(() -> adapter.findStudentIdsByAccountIds(accounts, limit)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> adapter.findActiveStudentIdsByAccountIds(accounts, limit)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> adapter.findActiveChatbotIdentitiesByAccountIds(accounts, null, limit))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void withdrawalHistorySeparatesUncoveredTimeFromAnEmptyCoveredPeriod() {
        var capture = Instant.parse("2026-11-28T01:00:00Z");
        var after = capture.plusSeconds(60);
        var later = after.plusSeconds(60);
        var row = mock(StudentJpaRepository.WithdrawalRow.class);
        when(row.getStudentId()).thenReturn(11L);
        when(row.getUserId()).thenReturn(21L);
        when(row.getWithdrawnAt()).thenReturn(after);
        when(repository.withdrawalCaptureStartedAt()).thenReturn(capture);
        when(repository.findWithdrawals(capture, later, 10)).thenReturn(List.of(row));
        when(repository.findWithdrawals(after, later, 10)).thenReturn(List.of());

        assertThat(adapter.findChatbotWithdrawals(capture.minusSeconds(120), capture.minusSeconds(60), 10).events()).isEmpty();
        assertThat(adapter.findChatbotWithdrawals(capture.minusSeconds(120), later, 10).events())
                .containsExactly(new Withdrawal(11L, 21L, after));
        assertThat(adapter.findChatbotWithdrawals(after, later, 10).events()).isEmpty();

        when(repository.withdrawalCaptureStartedAt()).thenReturn(null);
        assertThatThrownBy(() -> adapter.findChatbotWithdrawals(capture, later, 10)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> adapter.findChatbotWithdrawals(null, later, 10)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> adapter.findChatbotWithdrawals(capture, null, 10)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> adapter.findChatbotWithdrawals(later, capture, 10)).isInstanceOf(BusinessException.class);
        for (int limit : List.of(0, 52)) {
            assertThatThrownBy(() -> adapter.findChatbotWithdrawals(capture, later, limit)).isInstanceOf(BusinessException.class);
        }
    }

    private StudentJpaRepository.ActiveIdentityRow identityRow() {
        var row = mock(StudentJpaRepository.ActiveIdentityRow.class);
        when(row.getStudentId()).thenReturn(11L);
        when(row.getUserId()).thenReturn(21L);
        return row;
    }
}
