package com.lumie.assignment.adapter.out.persistence;

import com.lumie.assignment.adapter.in.internal.AssignmentServiceAdapter;
import com.lumie.assignment.api.AssignmentService.ChatbotSubmissionScore;
import com.lumie.assignment.api.AssignmentService.RecipientContext;
import com.lumie.assignment.api.AssignmentService.SubmissionCounts;
import com.lumie.assignment.application.service.AssignmentQueryService;
import com.lumie.assignment.application.service.ChatbotAssignmentQueryService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatbotAssignmentProjectionTest {
    private final AssignmentRecipientJpaRepository recipients = mock(AssignmentRecipientJpaRepository.class);
    private final AssignmentSubmissionJpaRepository submissions = mock(AssignmentSubmissionJpaRepository.class);
    private final AssignmentQueryService publicAssignments = mock(AssignmentQueryService.class);
    private final AssignmentServiceAdapter service = new AssignmentServiceAdapter(publicAssignments,
            new AssignmentRecipientPersistenceAdapter(recipients), new AssignmentSubmissionPersistenceAdapter(submissions),
            mock(ClassService.class), mock(ChatbotAssignmentQueryService.class));
    private final Instant asOf = Instant.parse("2026-11-25T10:15:00Z");

    @BeforeEach
    void tenant() {
        TenantContextHolder.setTenant("test");
        TenantContextHolder.setTenantId(7L);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void officialCountsRetainClassScopeStudentScopeAndTheAssignmentAudience() {
        var row = mock(AssignmentRecipientJpaRepository.SubmissionCountColumns.class);
        when(row.getRecipientCount()).thenReturn(2L);
        when(row.getSubmittedCount()).thenReturn(1L);
        when(recipients.submissionCountsForExam(9, false, List.of(0L), List.of(0L))).thenReturn(Optional.of(row));
        when(recipients.submissionCountsForExam(9, true, List.of(3L), List.of(21L))).thenReturn(Optional.of(row));
        when(recipients.submissionCountsForExam(9, true, List.of(0L), List.of(0L))).thenReturn(Optional.empty());
        when(recipients.storedRecipientForExam(9, 21)).thenReturn(Optional.of(true));
        when(recipients.targetClassIdsForExam(9)).thenReturn(List.of(3L));

        assertThat(service.recipientContextForExam(9, 21)).contains(new RecipientContext(true, List.of(3L)));
        assertThat(service.submissionCountsForExam(9, null, null)).contains(new SubmissionCounts(2, 1));
        assertThat(service.submissionCountsForExam(9, List.of(3L), List.of(21L))).contains(new SubmissionCounts(2, 1));
        assertThat(service.submissionCountsForExam(9, List.of(), List.of())).isEmpty();
        assertThat(service.submissionCountsForExam(9, null, List.of())).isEmpty();
    }

    @Test
    void emptyVisibleRosterIsDifferentFromAnUnrestrictedRoster() {
        when(recipients.unsubmittedStudentIdsForExam(9, false, List.of(0L), 50)).thenReturn(List.of(21L, 22L));
        when(recipients.unsubmittedStudentIdsForExam(9, true, List.of(21L), 50)).thenReturn(List.of(21L));

        assertThat(service.unsubmittedStudentIdsForExam(9, null, 50)).containsExactly(21L, 22L);
        assertThat(service.unsubmittedStudentIdsForExam(9, List.of(21L), 50)).containsExactly(21L);
        assertThat(service.unsubmittedStudentIdsForExam(9, List.of(), 50)).isEmpty();
    }

    @Test
    void historicalCoverageRowsAreNotStudentsAndUncoveredTimeStaysUnknown() {
        var covered = mock(AssignmentRecipientJpaRepository.ChatbotRecipientStatus.class);
        when(covered.getStudentId()).thenReturn(null);
        var student = mock(AssignmentRecipientJpaRepository.ChatbotRecipientStatus.class);
        when(student.getStudentId()).thenReturn(21L);
        when(student.getSubmitted()).thenReturn(true);
        when(recipients.findChatbotHistoryCoverage(11L, asOf)).thenReturn(List.of(covered));
        when(recipients.findChatbotSubmissionHistory(11L, asOf)).thenReturn(List.of(covered, student));
        when(recipients.findScopedChatbotSubmissionHistory(11L, asOf, java.util.Set.of(21L))).thenReturn(List.of(student));
        when(recipients.assignmentIdForExam(9)).thenReturn(Optional.of(11L));
        var history = mock(AssignmentRecipientJpaRepository.HistoricalUnsubmittedColumns.class);
        var missingStudent = mock(AssignmentRecipientJpaRepository.HistoricalUnsubmittedColumns.class);
        when(missingStudent.getStudentId()).thenReturn(null);
        when(history.getStudentId()).thenReturn(21L);
        when(recipients.unsubmittedHistory(11, asOf, 51)).thenReturn(List.of(missingStudent, history));

        assertThat(service.getChatbotSubmissionHistory("test", 11L, asOf, null).orElseThrow().recipientStudentIds())
                .containsExactly(21L);
        assertThat(service.getChatbotSubmissionHistory("test", 11L, asOf, List.of(21L)).orElseThrow().recipientCount())
                .isEqualTo(1);
        assertThat(service.getChatbotSubmissionHistory("test", 11L, asOf, List.of()).orElseThrow().recipientCount())
                .isZero();
        assertThat(service.historicalUnsubmittedIdsForExam(9, asOf, 51)).contains(List.of(21L));
        assertThat(service.historicalUnsubmittedIdsForExam(9, asOf.minusSeconds(1), 51)).isEmpty();
        assertThat(service.getChatbotSubmissionHistory("test", 11L, asOf.minusSeconds(1), null)).isEmpty();
        assertThat(service.getChatbotSubmissionHistory("test", 11L, null, null)).isEmpty();
    }

    @Test
    void invalidLimitsAndMissingTimeNeverReadARoster() {
        assertThatThrownBy(() -> service.historicalUnsubmittedIdsForExam(9, null, 1)).isInstanceOf(BusinessException.class);
        for (int limit : List.of(0, 52)) {
            assertThatThrownBy(() -> service.historicalUnsubmittedIdsForExam(9, asOf, limit))
                    .isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> service.unsubmittedStudentIdsForExam(9, null, limit))
                    .isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(recipients);
    }

    @Test
    void accountCanReadOnlyTheCurrentTenantRecipientAndScoreProjections() {
        when(publicAssignments.existsChatbotAssignment(11)).thenReturn(true);
        when(recipients.findStudentIdsByAssignmentId(11L)).thenReturn(List.of(21L));
        when(recipients.existsByAssignmentIdAndStudentId(11L, 21L)).thenReturn(true);
        var row = mock(AssignmentSubmissionJpaRepository.ChatbotSubmissionScore.class);
        when(row.getScore()).thenReturn(73);
        when(row.getExamResultId()).thenReturn(41L);
        when(submissions.findChatbotSubmissionScore(11L, 21L)).thenReturn(Optional.of(row));
        when(submissions.submissionScoreForExam(9, 21)).thenReturn(Optional.of(row));

        assertThat(service.hasChatbotAssignment("test", 11)).isTrue();
        assertThat(service.hasChatbotAssignment("other", 11)).isFalse();
        assertThat(service.getChatbotRecipientIds("test", 11)).containsExactly(21L);
        assertThat(service.getChatbotRecipientIds(null, 11)).isEmpty();
        assertThat(service.isChatbotRecipient("test", 11, 21)).isTrue();
        assertThat(service.isChatbotRecipient("other", 11, 21)).isFalse();
        assertThat(service.getChatbotSubmissionScore("test", 11L, 21L)).contains(new ChatbotSubmissionScore(73, 41L));
        assertThat(service.submissionScoreForExam(9, 21)).contains(new ChatbotSubmissionScore(73, 41L));
    }
}
