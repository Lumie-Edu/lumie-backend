package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentScoreComparison;
import com.lumie.ai.application.dto.request.SemanticQuery.RelativeClassGradeProjection;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.assignment.api.AssignmentService.ChatbotSubmissionScore;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.ChatbotClassMatch;
import com.lumie.classroom.api.ClassService.ChatbotClassMatches;
import com.lumie.classroom.api.ClassService.CurrentStudentCohort;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamChatbotService.*;
import com.lumie.student.api.StudentService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticOfficialScoreEvidenceTest {
    private static final String TENANT = "score-test";
    private static final String COMPARISON = "assignment_score_comparison";
    private static final String PROJECTION = "relative_class_grade_projection";
    private static final String ASSIGNMENT = "독해 과제";
    private static final String EXAM = "기말고사";
    private static final String CLASS = "A반";
    private static final String STUDENT = "가상 학생";
    private final AccessScope owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
    private final AccessScope instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(21L), List.of(31L), true);
    private final AuthService accounts = mock(AuthService.class);
    private final ExamChatbotService exams = mock(ExamChatbotService.class);
    private final AssignmentService assignments = mock(AssignmentService.class);
    private final ClassService classes = mock(ClassService.class);
    private final StudentService students = mock(StudentService.class);
    private final SemanticRelativeClassGradeProjectionReader projection =
            new SemanticRelativeClassGradeProjectionReader(classes, exams, accounts);
    private final SemanticAssignmentScoreComparisonReader comparison =
            new SemanticAssignmentScoreComparisonReader(exams, accounts, assignments, students);

    @BeforeEach
    void authenticateOwner() {
        TenantContextHolder.setTenant(TENANT);
        TenantContextHolder.setTenantId(7L);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
    }

    @Test
    void rejectsPermissionLossBeforeReadingExamScores() {
        var state = SemanticConversationState.empty(0);
        var comparisonQuery = new AssignmentScoreComparison(ASSIGNMENT, STUDENT);
        var gradeQuery = new RelativeClassGradeProjection(EXAM, CLASS, 5);
        assertThat(comparison.prepare(comparisonQuery, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(projection.prepare(gradeQuery, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(comparison.prepare(comparisonQuery, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(projection.prepare(gradeQuery, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> projection.prepare(new SemanticQuery.ActiveCount(true), 0, owner, state))
                .isInstanceOf(AiException.class);

        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> lookup(comparison, comparisonQuery, COMPARISON)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> lookup(projection, gradeQuery, PROJECTION)).isInstanceOf(AiException.class);
        verifyNoInteractions(exams, assignments, students, classes);
    }

    @Test
    void asksForMissingAssignmentAndRejectsDuplicateExamOrStudentMatches() {
        assertThat(comparison.render(lookup(comparison, new AssignmentScoreComparison(null, STUDENT), COMPARISON)))
                .contains("과제명을 알려 주세요");
        verifyNoInteractions(exams, students);
        var query = new AssignmentScoreComparison(ASSIGNMENT, STUDENT);
        assertThat(comparison.render(lookup(comparison, query, COMPARISON))).contains("제출 기록을 찾지 못했습니다");
        var exam = new ExamReference(11L, ASSIGNMENT, ExamPurpose.ASSIGNMENT);
        when(exams.findPurposeExams(ASSIGNMENT, ExamPurpose.ASSIGNMENT)).thenReturn(List.of(
                exam, new ExamReference(12L, ASSIGNMENT, ExamPurpose.ASSIGNMENT)));
        var ambiguousExam = lookup(comparison, query, COMPARISON);
        assertThat(ambiguousExam.complete()).isFalse();
        assertThat(comparison.render(ambiguousExam)).contains("여러 개");
        when(exams.findPurposeExams(ASSIGNMENT, ExamPurpose.ASSIGNMENT)).thenReturn(List.of(exam));
        when(accounts.findAccountIdsByDisplayName(STUDENT, 1001)).thenReturn(List.of(21L));
        when(students.findStudentIdsByAccountIds(List.of(21L), 2)).thenReturn(List.of(31L, 32L));
        assertThat(lookup(comparison, query, COMPARISON).complete()).isFalse();
        verifyNoInteractions(assignments);
    }

    @Test
    void verifiesTheOfficialScoreAgainstTheExactLinkedResultExamAndStudent() {
        when(exams.findPurposeExams(ASSIGNMENT, ExamPurpose.ASSIGNMENT))
                .thenReturn(List.of(new ExamReference(11L, ASSIGNMENT, ExamPurpose.ASSIGNMENT)));
        when(accounts.findAccountIdsByDisplayName(STUDENT, 1001)).thenReturn(List.of(21L));
        when(students.findStudentIdsByAccountIds(List.of(21L), 2)).thenReturn(List.of(31L));
        var query = new AssignmentScoreComparison(ASSIGNMENT, STUDENT);
        assertThat(comparison.render(lookup(comparison, query, COMPARISON))).contains("제출 기록을 찾지 못했습니다");
        when(assignments.submissionScoreForExam(11L, 31L)).thenReturn(
                Optional.of(new ChatbotSubmissionScore(78, null)),
                Optional.of(new ChatbotSubmissionScore(78, 32L)),
                Optional.of(new ChatbotSubmissionScore(78, 33L)),
                Optional.of(new ChatbotSubmissionScore(null, 33L)));
        when(exams.officialLinkedScore(11L, 31L, 33L)).thenReturn(Optional.of(84));
        assertThat(comparison.render(lookup(comparison, query, COMPARISON))).contains("점수를 확정할 수 없습니다");
        assertThat(comparison.render(lookup(comparison, query, COMPARISON))).contains("점수를 확정할 수 없습니다");
        assertThat(comparison.render(lookup(comparison, query, COMPARISON)))
                .contains("저장된 점수는 78점", "공식 시험 점수는 84점");
        assertThat(comparison.render(lookup(comparison, query, COMPARISON)))
                .contains("과제 점수 기록은 없습니다", "공식 시험 점수는 84점");
    }

    @Test
    void classGradesRejectMissingAndAmbiguousClassesAndNonOfficialExamNames() {
        var query = new RelativeClassGradeProjection(EXAM, CLASS, 5);
        var row = new ChatbotClassMatch(21L, CLASS, null, null);
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(
                new ChatbotClassMatches(List.of(), 0), new ChatbotClassMatches(List.of(row), 2),
                new ChatbotClassMatches(List.of(row), 1));
        assertThat(projection.render(lookup(projection, query, PROJECTION))).contains("반을 찾지 못했습니다");
        assertThat(projection.render(lookup(projection, query, PROJECTION))).contains("여러 개");
        verifyNoInteractions(exams);
        assertThat(projection.render(lookup(projection, query, PROJECTION))).contains("공식 시험을 찾지 못했습니다");
        when(exams.findPurposeExams(EXAM, ExamPurpose.EXAM_MANAGEMENT)).thenReturn(List.of(
                new ExamReference(11L, EXAM, ExamPurpose.EXAM_MANAGEMENT),
                new ExamReference(12L, EXAM, ExamPurpose.EXAM_MANAGEMENT)));
        assertThat(lookup(projection, query, PROJECTION).complete()).isFalse();
    }

    @Test
    void scopesTheDisplayedGradesToTheCurrentClassWhilePreservingTheOfficialProjection() {
        var query = new RelativeClassGradeProjection(EXAM, CLASS, 5);
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(
                new ChatbotClassMatches(List.of(new ChatbotClassMatch(21L, CLASS, null, null)), 1));
        when(exams.findPurposeExams(EXAM, ExamPurpose.EXAM_MANAGEMENT))
                .thenReturn(List.of(new ExamReference(11L, EXAM, ExamPurpose.EXAM_MANAGEMENT)));
        when(classes.getChatbotCurrentCohort(TENANT, List.of(21L), null))
                .thenReturn(new CurrentStudentCohort(List.of(31L, 32L), 2));

        assertThat(projection.render(lookup(projection, query, PROJECTION))).contains("공식 시험을 찾지 못했습니다");
        when(exams.classRelativeGradeProjection(11L, 5, List.of(31L, 32L))).thenReturn(
                Optional.of(new GradeProjection(GradeOutcome.NOT_GRADED, null, null, null, null, false, false, List.of())),
                Optional.of(new GradeProjection(GradeOutcome.AVAILABLE, GradeMode.RELATIVE, 5, null, null, false, false, List.of())),
                Optional.of(new GradeProjection(GradeOutcome.AVAILABLE, GradeMode.RELATIVE, 5, null, null, true, true,
                        List.of(new GradeRow(84, 2, 1)))));
        assertThat(projection.render(lookup(projection, query, PROJECTION))).contains("등급 산출 대상이 아닙니다");
        var empty = lookup(projection, query, PROJECTION);
        assertThat(empty.complete()).isTrue();
        assertThat(projection.render(empty)).contains("5등급 결과", "공식 응시 결과는 없습니다");
        var graded = lookup(projection, query, PROJECTION);
        assertThat(graded.complete()).isFalse();
        assertThat(projection.render(graded)).contains("5등급 시뮬레이션", "84점 → 2등급 (1건)", "일부 점수");
    }

    private Result lookup(SemanticDomainReader reader, SemanticQuery query, String population) {
        return reader.read(new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), population, owner.stamp()), owner);
    }
}
