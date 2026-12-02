package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentSubmissionRate;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentUnsubmitted;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentUnsubmittedHistory;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.assignment.api.AssignmentService.SubmissionCounts;
import com.lumie.auth.api.AuthService;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamChatbotService.ExamPurpose;
import com.lumie.exam.api.ExamChatbotService.ExamReference;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.StudentAccountLink;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticAssignmentSubmissionEvidenceTest {
    private static final long ASSIGNMENT_EXAM = 11L;
    private static final String NAME = "독해 과제";
    private static final String RATE = "assignment_submission_rate";
    private static final String HISTORY = "assignment_unsubmitted_history";
    private static final Instant AS_OF = Instant.parse("2026-11-30T04:00:00Z");
    private final AccessScope owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
    private final AccessScope instructor = new AccessScope(7L, 51L, "INSTRUCTOR", List.of(21L), List.of(31L, 32L), true);
    private final ExamChatbotService exams = mock(ExamChatbotService.class);
    private final AuthService accounts = mock(AuthService.class);
    private final AssignmentService assignments = mock(AssignmentService.class);
    private final StudentService students = mock(StudentService.class);
    private final SemanticAssignmentSubmissionRateReader rates =
            new SemanticAssignmentSubmissionRateReader(exams, assignments, accounts, students);
    private final SemanticAssignmentUnsubmittedHistoryReader history =
            new SemanticAssignmentUnsubmittedHistoryReader(exams, accounts, assignments, students);

    @Test
    void ratesDifferentiateAmbiguousMissingEmptyAndRecordedSubmissions() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var query = new AssignmentSubmissionRate(NAME);
        var state = SemanticConversationState.empty(0);
        assertThat(rates.prepare(query, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(rates.prepare(query, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> rates.prepare(new SemanticQuery.ActiveCount(true), 0, owner, state))
                .isInstanceOf(AiException.class);

        var missing = lookup(rates, query, RATE, owner);
        assertThat(missing.values()).isEqualTo(new AssignmentSubmissionRateEvidence(
                AssignmentRateOutcome.NOT_FOUND, NAME, 0, 0));
        assertThat(rates.render(missing)).contains("찾지 못했습니다");
        seedMultipleExams();
        var ambiguous = lookup(rates, query, RATE, owner);
        assertThat(ambiguous.complete()).isFalse();
        assertThat(rates.render(ambiguous)).contains("여러 개");
        verifyNoInteractions(assignments, students);
        seedExam();
        when(assignments.submissionCountsForExam(ASSIGNMENT_EXAM, null, null)).thenReturn(
                Optional.of(new SubmissionCounts(0, 0)), Optional.of(new SubmissionCounts(3, 2)));
        assertThat(rates.render(lookup(rates, query, RATE, owner))).contains("산정할 수 없습니다");
        assertThat(rates.render(lookup(rates, query, RATE, owner))).contains("66.7%", "3명 중 2명");
    }

    @Test
    void listsOnlyTheScopedMissingStudentsAndFencesARevokedActor() {
        seedExam();
        var query = new AssignmentUnsubmitted(NAME);
        when(assignments.submissionCountsForExam(ASSIGNMENT_EXAM, instructor.classIds(), instructor.studentIds()))
                .thenReturn(Optional.of(new SubmissionCounts(2, 1)));
        when(accounts.getActiveUserRole(51L)).thenReturn(Optional.of("INSTRUCTOR"));
        when(assignments.unsubmittedStudentIdsForExam(ASSIGNMENT_EXAM, instructor.studentIds(), 50)).thenReturn(List.of(31L));
        when(students.findAccountLinksByStudentIds(List.of(31L))).thenReturn(List.of(new StudentAccountLink(31L, 101L)));
        when(accounts.getUserDisplayNames(List.of(101L))).thenReturn(Map.of(101L, "대상 학생"));
        var visible = lookup(rates, query, RATE, instructor);
        assertThat(visible.values()).isEqualTo(new AssignmentUnsubmittedEvidence(
                AssignmentRateOutcome.FOUND, NAME, 1, List.of("대상 학생"), 0, false));
        assertThat(rates.render(visible)).contains("현재 허용된 학생", "대상 학생");
        when(accounts.getActiveUserRole(51L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> lookup(rates, query, RATE, instructor)).isInstanceOf(AiException.class);
    }

    @Test
    void missingNamesAndTruncationNeverChangeTheOfficialUnsubmittedCount() {
        seedExam();
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var query = new AssignmentUnsubmitted(NAME);
        when(assignments.submissionCountsForExam(ASSIGNMENT_EXAM, null, null)).thenReturn(
                Optional.of(new SubmissionCounts(3, 3)), Optional.of(new SubmissionCounts(53, 2)));
        var empty = lookup(rates, query, RATE, owner);
        assertThat(empty.values()).isEqualTo(new AssignmentUnsubmittedEvidence(
                AssignmentRateOutcome.FOUND, NAME, 0, List.of(), 0, false));
        assertThat(empty.complete()).isTrue();

        var page = LongStream.range(100, 150).boxed().toList();
        when(assignments.unsubmittedStudentIdsForExam(ASSIGNMENT_EXAM, null, 50)).thenReturn(List.of(), page);
        assertThatThrownBy(() -> lookup(rates, query, RATE, owner)).isInstanceOf(AiException.class);
        when(students.findAccountLinksByStudentIds(page)).thenReturn(List.of(new StudentAccountLink(100L, 20L)));
        when(accounts.getUserDisplayNames(List.of(20L))).thenReturn(Map.of(20L, "표시 가능한 학생"));
        var partial = lookup(rates, query, RATE, owner);
        assertThat(partial.values()).isEqualTo(new AssignmentUnsubmittedEvidence(
                AssignmentRateOutcome.FOUND, NAME, 51, List.of("표시 가능한 학생"), 49, true));
        assertThat(partial.complete()).isFalse();
        assertThat(rates.render(partial)).contains("51명", "이름 확인 불가 49명", "일부 이름만");
    }

    @Test
    void historyDistinguishesMissingSnapshotFromAConfirmedEmptyRoster() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var query = new AssignmentUnsubmittedHistory(NAME, AS_OF);
        var state = SemanticConversationState.empty(0);
        assertThat(history.prepare(query, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(history.prepare(query, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        var clarification = lookup(history, new AssignmentUnsubmittedHistory(NAME, null), HISTORY, owner);
        assertThat(history.render(clarification)).contains("기준 날짜와 시간");
        assertThat(history.render(lookup(history, query, HISTORY, owner))).contains("찾지 못했습니다");
        seedMultipleExams();
        assertThat(history.render(lookup(history, query, HISTORY, owner))).contains("여러 개");
        seedExam();
        assertThat(history.render(lookup(history, query, HISTORY, owner))).contains("이력이 확인되지 않아");
        when(assignments.historicalUnsubmittedIdsForExam(ASSIGNMENT_EXAM, AS_OF, 51))
                .thenReturn(Optional.of(List.of()));
        var knownEmpty = lookup(history, query, HISTORY, owner);
        assertThat(knownEmpty.complete()).isTrue();
        assertThat(history.render(knownEmpty)).contains("2026-11-30 13:00:00 KST", "미제출자는 없었습니다");
    }

    @Test
    void historyReturnsOnlyTheFirstFiftyRowsAndReportsUnavailableNames() {
        seedExam();
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var historicalIds = LongStream.range(100, 151).boxed().toList();
        when(assignments.historicalUnsubmittedIdsForExam(ASSIGNMENT_EXAM, AS_OF, 51))
                .thenReturn(Optional.of(historicalIds));
        when(students.findAccountLinksByStudentIds(historicalIds.subList(0, 50)))
                .thenReturn(List.of(new StudentAccountLink(100L, 20L), new StudentAccountLink(101L, 21L)));
        when(accounts.getUserDisplayNames(argThat(ids -> ids.size() == 2 && ids.containsAll(List.of(20L, 21L)))))
                .thenReturn(Map.of(20L, "기록된 학생", 21L, " "));
        var result = lookup(history, new AssignmentUnsubmittedHistory(NAME, AS_OF), HISTORY, owner);
        assertThat(result.values()).isEqualTo(new AssignmentUnsubmittedHistoryEvidence(
                AssignmentUnsubmittedHistoryOutcome.FOUND, NAME, AS_OF, List.of("기록된 학생"), 49, true));
        assertThat(result.complete()).isFalse();
        assertThat(history.render(result)).contains("기록된 학생", "현재 이름 확인 불가 49명", "일부만 표시");
    }

    private void seedExam() {
        when(exams.findPurposeExams(NAME, ExamPurpose.ASSIGNMENT))
                .thenReturn(List.of(new ExamReference(ASSIGNMENT_EXAM, NAME, ExamPurpose.ASSIGNMENT)));
    }

    private void seedMultipleExams() {
        when(exams.findPurposeExams(NAME, ExamPurpose.ASSIGNMENT)).thenReturn(List.of(
                new ExamReference(ASSIGNMENT_EXAM, NAME, ExamPurpose.ASSIGNMENT),
                new ExamReference(12L, NAME, ExamPurpose.ASSIGNMENT)));
    }

    private static Result lookup(SemanticDomainReader reader, SemanticQuery query, String population, AccessScope scope) {
        return reader.read(new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), population, scope.stamp()), scope);
    }
}
