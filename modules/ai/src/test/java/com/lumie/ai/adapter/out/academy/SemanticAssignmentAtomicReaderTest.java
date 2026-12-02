package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentAtomicOperation;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentAtomicRead;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentAtomicEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentAtomicOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.assignment.api.AssignmentService.ChatbotSubmissionScore;
import com.lumie.assignment.api.AssignmentService.ChatbotSubmissionSummary;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.lumie.ai.application.dto.request.SemanticQuery.AssignmentAtomicOperation.CURRENT_SUBMISSIONS;
import static com.lumie.ai.application.dto.request.SemanticQuery.AssignmentAtomicOperation.HISTORICAL_UNSUBMITTED;
import static com.lumie.ai.application.dto.request.SemanticQuery.AssignmentAtomicOperation.RECIPIENT_COUNT;
import static com.lumie.ai.application.dto.request.SemanticQuery.AssignmentAtomicOperation.SUBMISSION_SCORE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticAssignmentAtomicReaderTest {
    private static final String TENANT = "assignment-test";
    private static final String POPULATION = "assignment_atomic_read";
    private static final long ASSIGNMENT_ID = 19L;
    private static final long STUDENT_ID = 31L;
    private final AccessScope owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
    private final AssignmentService assignments = mock(AssignmentService.class);
    private final SemanticAssignmentAtomicReader reader = new SemanticAssignmentAtomicReader(assignments);

    @BeforeEach
    void setTenant() {
        TenantContextHolder.setTenant(TENANT);
        TenantContextHolder.setTenantId(7L);
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
    }

    @Test
    void authorizedPlanCannotReadWithAnotherTenantOrIncompleteInputs() {
        var query = query(RECIPIENT_COUNT);
        var plan = plan(query);
        assertThatThrownBy(() -> reader.read(plan, new AccessScope(9L, 41L, "OWNER", List.of(), List.of(), true)))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.read(plan, new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), false)))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.read(plan, new AccessScope(7L, 41L, "INSTRUCTOR", List.of(), List.of(), true)))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> read(new AssignmentAtomicRead(SUBMISSION_SCORE, "19", null, null)))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> read(new AssignmentAtomicRead(HISTORICAL_UNSUBMITTED, "19", null, null)))
                .isInstanceOf(AiException.class);
        verifyNoInteractions(assignments);
    }

    @Test
    void anUnknownAssignmentNeverResolvesRecipientCountsOrStudentScores() {
        var result = read(query(RECIPIENT_COUNT));
        assertThat(value(result).outcome()).isEqualTo(AssignmentAtomicOutcome.NOT_AVAILABLE);
        assertThat(value(result).recipientCount()).isNull();
        assertThat(reader.render(result)).contains("해당 과제를 확인할 수 없습니다");
        verify(assignments, never()).getChatbotRecipientIds(anyString(), anyLong());
        verify(assignments, never()).getChatbotSubmissionSummary(anyString(), anyLong(), any());
    }

    @Test
    void currentSubmissionsUseTheFixedRosterAndDistinguishMissingRateFromZeroRate() {
        when(assignments.hasChatbotAssignment(TENANT, ASSIGNMENT_ID)).thenReturn(true);
        when(assignments.getChatbotRecipientIds(TENANT, ASSIGNMENT_ID)).thenReturn(List.of(STUDENT_ID, 32L));
        var recipients = read(query(RECIPIENT_COUNT));
        assertThat(value(recipients).recipientCount()).isEqualTo(2L);
        assertThat(reader.render(recipients)).contains("고정 대상자는 2명");

        when(assignments.getChatbotSubmissionSummary(TENANT, ASSIGNMENT_ID, null)).thenReturn(
                new ChatbotSubmissionSummary(0, 0, null, List.of(), List.of()),
                new ChatbotSubmissionSummary(2, 0, 0.0, List.of(STUDENT_ID, 32L), List.of(STUDENT_ID, 32L)));
        assertThat(reader.render(read(query(CURRENT_SUBMISSIONS)))).contains("대상자가 없어 제출률은 없습니다");
        assertThat(reader.render(read(query(CURRENT_SUBMISSIONS)))).contains("미제출 2명", "제출률은 0.00%");
    }

    @Test
    void historicalReadsDoNotUseCurrentCountsWhenTimeOrSnapshotIsUnavailable() {
        when(assignments.hasChatbotAssignment(TENANT, ASSIGNMENT_ID)).thenReturn(true);
        var future = new AssignmentAtomicRead(HISTORICAL_UNSUBMITTED, "19", null, Instant.now().plusSeconds(86400));
        assertThat(reader.render(read(future))).contains("확인할 수 있는 제출 이력이 없습니다");
        verify(assignments, never()).getChatbotSubmissionHistory(anyString(), anyLong(), any(), any());

        var time = Instant.parse("2026-11-30T03:00:00Z");
        var historical = new AssignmentAtomicRead(HISTORICAL_UNSUBMITTED, "19", null, time);
        when(assignments.getChatbotSubmissionHistory(TENANT, ASSIGNMENT_ID, time, null)).thenReturn(
                Optional.empty(), Optional.of(new ChatbotSubmissionSummary(2, 1, 50.0,
                        List.of(STUDENT_ID), List.of(STUDENT_ID, 32L))));
        assertThat(value(read(historical)).outcome()).isEqualTo(AssignmentAtomicOutcome.NO_HISTORY);
        var result = read(historical);
        assertThat(value(result).unsubmittedCount()).isEqualTo(1L);
        assertThat(reader.render(result)).contains(time.toString(), "미제출은 1명");
        verify(assignments, never()).getChatbotSubmissionSummary(anyString(), anyLong(), any());
    }

    @Test
    void scoreRequiresMembershipAndKeepsZeroDistinctFromAnUnrecordedScore() {
        when(assignments.hasChatbotAssignment(TENANT, ASSIGNMENT_ID)).thenReturn(true);
        var query = new AssignmentAtomicRead(SUBMISSION_SCORE, "19", "31", null);
        assertThat(value(read(query)).outcome()).isEqualTo(AssignmentAtomicOutcome.NO_SCORE);
        verify(assignments, never()).getChatbotSubmissionScore(anyString(), anyLong(), anyLong());

        when(assignments.isChatbotRecipient(TENANT, ASSIGNMENT_ID, STUDENT_ID)).thenReturn(true);
        when(assignments.getChatbotSubmissionScore(TENANT, ASSIGNMENT_ID, STUDENT_ID)).thenReturn(
                Optional.empty(), Optional.of(new ChatbotSubmissionScore(null, null)),
                Optional.of(new ChatbotSubmissionScore(0, 71L)));
        assertThat(reader.render(read(query))).contains("저장된 제출 점수를 확인할 수 없습니다");
        assertThat(reader.render(read(query))).contains("저장된 제출 점수: 없음", "참조 ID: 없음");
        assertThat(reader.render(read(query))).contains("저장된 제출 점수: 0점", "참조 ID: 71");
    }

    private static AssignmentAtomicRead query(AssignmentAtomicOperation operation) {
        return new AssignmentAtomicRead(operation, "19", null, null);
    }

    private ResolvedPlan plan(AssignmentAtomicRead query) {
        return new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), POPULATION, owner.stamp());
    }

    private Result read(AssignmentAtomicRead query) {
        return reader.read(plan(query), owner);
    }

    private static AssignmentAtomicEvidence value(Result result) {
        return (AssignmentAtomicEvidence) result.values();
    }
}
