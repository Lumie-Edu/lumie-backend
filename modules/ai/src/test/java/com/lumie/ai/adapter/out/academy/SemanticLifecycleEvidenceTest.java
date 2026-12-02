package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.StaffTerminationPreview;
import com.lumie.ai.application.dto.request.SemanticQuery.WithdrawalsThisMonth;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.auth.api.AuthService.NamedAccount;
import com.lumie.common.util.ReportingTime;
import com.lumie.staff.api.StaffService;
import com.lumie.staff.api.StaffService.TerminationCandidate;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.Withdrawal;
import com.lumie.student.api.StudentService.WithdrawalHistory;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticLifecycleEvidenceTest {
    private static final String TERMINATION = "staff_termination_preview";
    private static final String WITHDRAWALS = "student_withdrawal_events_this_month";
    private static final long ACTOR = 41L;
    private final AccessScope owner = new AccessScope(7L, ACTOR, "OWNER", List.of(), List.of(), true);
    private final AccessScope instructor = new AccessScope(7L, ACTOR, "INSTRUCTOR", List.of(), List.of(), true);
    private final AuthService auth = mock(AuthService.class);
    private final StaffService staff = mock(StaffService.class);
    private final StudentService students = mock(StudentService.class);
    private final SemanticStaffTerminationReader terminations = new SemanticStaffTerminationReader(auth, staff);
    private final SemanticStudentWithdrawalReader withdrawals = new SemanticStudentWithdrawalReader(students, auth, 2);

    @Test
    void preparationAndExecutionRequireAnAuthorizedCurrentPrincipal() {
        var termination = new StaffTerminationPreview("가상 강사");
        var withdrawal = new WithdrawalsThisMonth();
        var state = SemanticConversationState.empty(0);
        assertThat(terminations.prepare(termination, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(terminations.prepare(termination, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(withdrawals.prepare(withdrawal, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(withdrawals.prepare(withdrawal, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> terminations.prepare(new StaffTerminationPreview(null), 0, owner, state))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> lookup(terminations, termination, TERMINATION)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> lookup(withdrawals, withdrawal, WITHDRAWALS)).isInstanceOf(AiException.class);
        verifyNoInteractions(staff, students);
    }

    @Test
    void terminationPreviewDoesNotSelectAnUnknownOrAmbiguousEmployee() {
        authorizeOwner();
        var query = new StaffTerminationPreview("가상 강사");
        assertTermination(query, StaffTerminationOutcome.NOT_FOUND, "찾지 못했습니다");
        when(auth.findAccountsByDisplayName("가상 강사", 2)).thenReturn(
                List.of(new NamedAccount(51L, "가상 강사"), new NamedAccount(52L, "가상 강사")));
        assertTermination(query, StaffTerminationOutcome.AMBIGUOUS, "여러 개");
        verifyNoInteractions(staff);
        when(auth.findAccountsByDisplayName("가상 강사", 2)).thenReturn(List.of(new NamedAccount(51L, "가상 강사")));
        assertTermination(query, StaffTerminationOutcome.NOT_FOUND, "찾지 못했습니다");
    }

    @Test
    void terminationPreviewRejectsSelfPeersAndMissingRolesAndSealsTheCurrentVersion() {
        authorizeOwner();
        var query = new StaffTerminationPreview("가상 강사");
        when(auth.findAccountsByDisplayName("가상 강사", 2)).thenReturn(List.of(new NamedAccount(ACTOR, "가상 강사")));
        when(staff.findTerminationCandidate(ACTOR)).thenReturn(Optional.of(new TerminationCandidate(81L, 3L, true)));
        when(auth.getUserRoles(List.of(ACTOR))).thenReturn(Map.of(ACTOR, "OWNER"));
        assertTermination(query, StaffTerminationOutcome.FORBIDDEN, "현재 권한");

        when(auth.findAccountsByDisplayName("가상 강사", 2)).thenReturn(List.of(new NamedAccount(51L, "가상 강사")));
        when(staff.findTerminationCandidate(51L)).thenReturn(Optional.of(new TerminationCandidate(82L, 4L, true)));
        assertTermination(query, StaffTerminationOutcome.FORBIDDEN, "현재 권한");
        when(auth.getUserRoles(List.of(51L))).thenReturn(Map.of(51L, "OWNER"));
        assertTermination(query, StaffTerminationOutcome.FORBIDDEN, "현재 권한");
        when(auth.getUserRoles(List.of(51L))).thenReturn(Map.of(51L, "INSTRUCTOR"));
        when(staff.findTerminationCandidate(51L)).thenReturn(
                Optional.of(new TerminationCandidate(82L, 4L, false)),
                Optional.of(new TerminationCandidate(82L, 5L, true)));
        assertTermination(query, StaffTerminationOutcome.INACTIVE, "이미 비활성");
        var ready = lookup(terminations, query, TERMINATION);
        assertThat(ready.complete()).isTrue();
        assertThat(ready.values()).isEqualTo(new StaffTerminationEvidence(
                StaffTerminationOutcome.READY, "가상 강사", new StaffTerminationTarget(82L, 51L, 5L)));
        assertThat(terminations.render(ready)).contains("가상 강사", "승인하면");
    }

    @Test
    void withdrawalsUseTheSeoulMonthAndReturnPartialHistoryWithoutGuessingNames() {
        authorizeOwner();
        when(students.findChatbotWithdrawals(any(), any(), eq(3))).thenAnswer(call -> {
            Instant from = call.getArgument(0);
            Instant asOf = call.getArgument(1);
            assertThat(from).isEqualTo(YearMonth.from(asOf.atZone(ReportingTime.ZONE)).atDay(1)
                    .atStartOfDay(ReportingTime.ZONE).toInstant());
            return new WithdrawalHistory(from.plusSeconds(600), List.of(
                    new Withdrawal(21L, 31L, from.plusSeconds(900)),
                    new Withdrawal(22L, 32L, from.plusSeconds(1000)),
                    new Withdrawal(23L, 33L, from.plusSeconds(1100))));
        });
        when(auth.getUserDisplayNames(List.of(31L, 32L))).thenReturn(Map.of(31L, "확인된 학생"));

        var result = lookup(withdrawals, new WithdrawalsThisMonth(), WITHDRAWALS);
        var evidence = (StudentWithdrawals) result.values();
        assertThat(evidence.fullMonthCovered()).isFalse();
        assertThat(evidence.truncated()).isTrue();
        assertThat(evidence.withdrawals()).extracting(WithdrawalRow::studentId).containsExactly(21L, 22L);
        assertThat(result.complete()).isFalse();
        assertThat(withdrawals.render(result)).contains("확인된 학생", "이름 미확인", "KST", "가장 이른 기록 2건");
    }

    @Test
    void withdrawalsTreatOnlyAFullyCoveredMonthAsComplete() {
        authorizeOwner();
        when(students.findChatbotWithdrawals(any(), any(), eq(3)))
                .thenAnswer(call -> new WithdrawalHistory(call.getArgument(0), List.of()));
        var empty = lookup(withdrawals, new WithdrawalsThisMonth(), WITHDRAWALS);
        assertThat(empty.complete()).isTrue();
        assertThat(withdrawals.render(empty)).contains("기록된 이번 달 퇴원 이력이 없습니다");
        assertThatThrownBy(() -> new SemanticStudentWithdrawalReader(students, auth, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SemanticStudentWithdrawalReader(students, auth, 51))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void authorizeOwner() {
        when(auth.getActiveUserRole(ACTOR)).thenReturn(Optional.of("OWNER"));
    }

    private Result lookup(SemanticDomainReader reader, SemanticQuery query, String population) {
        return reader.read(new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), population, owner.stamp()), owner);
    }

    private void assertTermination(StaffTerminationPreview query, StaffTerminationOutcome outcome, String rendered) {
        var result = lookup(terminations, query, TERMINATION);
        assertThat(result.values()).isEqualTo(new StaffTerminationEvidence(outcome, null, null));
        assertThat(result.complete()).isFalse();
        assertThat(terminations.render(result)).contains(rendered);
    }
}
