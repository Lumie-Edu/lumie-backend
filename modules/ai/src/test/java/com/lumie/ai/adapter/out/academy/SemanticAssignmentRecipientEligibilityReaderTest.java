package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery.ActiveCount;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentRecipientEligibility;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentEligibilityOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentRecipientEligibilityEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.assignment.api.AssignmentService.RecipientContext;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.ChatbotClassMatch;
import com.lumie.classroom.api.ClassService.ChatbotClassMatches;
import com.lumie.classroom.api.ClassService.MembershipState;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamChatbotService.ExamPurpose;
import com.lumie.exam.api.ExamChatbotService.ExamReference;
import com.lumie.student.api.StudentService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticAssignmentRecipientEligibilityReaderTest {
    private static final String TENANT = "recipient-test";
    private static final String POPULATION = "assignment_recipient_eligibility";
    private static final long ACTOR = 41L;
    private static final String ASSIGNMENT = "독해 과제";
    private static final String STUDENT = "가상 학생";
    private static final String CLASS = "A반";
    private static final AssignmentRecipientEligibility QUERY = new AssignmentRecipientEligibility(ASSIGNMENT, STUDENT, CLASS);
    private static final ExamReference LINKED_EXAM = new ExamReference(11L, ASSIGNMENT, ExamPurpose.ASSIGNMENT);
    private final AccessScope owner = scope("OWNER", true);
    private final ExamChatbotService exams = mock(ExamChatbotService.class);
    private final AuthService accounts = mock(AuthService.class);
    private final AssignmentService assignments = mock(AssignmentService.class);
    private final ClassService classes = mock(ClassService.class);
    private final StudentService students = mock(StudentService.class);
    private final SemanticAssignmentRecipientEligibilityReader reader =
            new SemanticAssignmentRecipientEligibilityReader(exams, accounts, assignments, classes, students);

    @BeforeEach
    void tenant() {
        TenantContextHolder.setTenant(TENANT);
        TenantContextHolder.setTenantId(7L);
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
    }

    @Test
    void preparationAndReadRecheckScopeAndTheCurrentActorRole() {
        var empty = SemanticConversationState.empty(0);
        assertThat(reader.prepare(QUERY, 0, owner, empty).resolution()).isEqualTo(Resolution.READY);
        assertThat(reader.prepare(QUERY, 0, scope("MANAGER", true), empty).resolution()).isEqualTo(Resolution.READY);
        assertThat(reader.prepare(QUERY, 0, scope("INSTRUCTOR", true), empty).resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(reader.prepare(QUERY, 0, scope("OWNER", false), empty).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> reader.prepare(new ActiveCount(true), 0, owner, empty)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.prepare(new AssignmentRecipientEligibility(ASSIGNMENT, null, CLASS), 0, owner, empty))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.prepare(new AssignmentRecipientEligibility(ASSIGNMENT, STUDENT, null), 0, owner, empty))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> lookup(QUERY, scope("INSTRUCTOR", true))).isInstanceOf(AiException.class);
        when(accounts.getActiveUserRole(ACTOR)).thenReturn(Optional.of("MANAGER"));
        assertThatThrownBy(() -> lookup(QUERY, owner)).isInstanceOf(AiException.class);
        verifyNoInteractions(exams, assignments, classes, students);
    }

    @Test
    void asksForAssignmentAndKeepsAmbiguousExamAndClassFromEnteringStudentLookup() {
        when(accounts.getActiveUserRole(ACTOR)).thenReturn(Optional.of("OWNER"));
        var missing = lookup(new AssignmentRecipientEligibility(null, STUDENT, CLASS), owner);
        assertThat(evidence(missing).outcome()).isEqualTo(AssignmentEligibilityOutcome.MISSING_ASSIGNMENT);
        assertThat(reader.render(missing)).contains("과제명을", STUDENT, CLASS);
        verifyNoInteractions(exams, classes, students, assignments);

        var absent = lookup(QUERY, owner);
        assertThat(evidence(absent).outcome()).isEqualTo(AssignmentEligibilityOutcome.NOT_FOUND);
        assertThat(reader.render(absent)).contains("찾지 못했습니다");

        when(exams.findPurposeExams(ASSIGNMENT, ExamPurpose.ASSIGNMENT)).thenReturn(List.of(
                LINKED_EXAM, new ExamReference(12L, ASSIGNMENT, ExamPurpose.ASSIGNMENT)));
        ambiguous(lookup(QUERY, owner));
        when(exams.findPurposeExams(ASSIGNMENT, ExamPurpose.ASSIGNMENT)).thenReturn(List.of(LINKED_EXAM));
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(
                new ChatbotClassMatches(List.of(), 0),
                new ChatbotClassMatches(List.of(new ChatbotClassMatch(51L, CLASS, null, null)), 2),
                new ChatbotClassMatches(List.of(), 1));
        assertThat(evidence(lookup(QUERY, owner)).outcome()).isEqualTo(AssignmentEligibilityOutcome.NOT_FOUND);
        ambiguous(lookup(QUERY, owner));
        ambiguous(lookup(QUERY, owner));
        verifyNoInteractions(students, assignments);
    }

    @Test
    void boundsNameResolutionAndRejectsAnAmbiguousStudent() {
        seedClassAndAssignment();
        when(accounts.findAccountIdsByDisplayName(STUDENT, 1001))
                .thenReturn(LongStream.rangeClosed(1, 1001).boxed().toList());
        ambiguous(lookup(QUERY, owner));
        verifyNoInteractions(students);
        when(accounts.findAccountIdsByDisplayName(STUDENT, 1001)).thenReturn(List.of(21L, 22L));
        when(students.findStudentIdsByAccountIds(List.of(21L, 22L), 2)).thenReturn(
                List.of(), List.of(31L, 32L));
        assertThat(evidence(lookup(QUERY, owner)).outcome()).isEqualTo(AssignmentEligibilityOutcome.NOT_FOUND);
        ambiguous(lookup(QUERY, owner));
        verifyNoInteractions(assignments);
    }

    @Test
    void keepsCurrentEnrollmentSeparateFromStoredAssignmentRecipients() {
        seedClassAndAssignment();
        when(accounts.findAccountIdsByDisplayName(STUDENT, 1001)).thenReturn(List.of(21L));
        when(students.findStudentIdsByAccountIds(List.of(21L), 2)).thenReturn(List.of(31L));
        when(classes.chatbotMembershipState(31L, List.of(51L))).thenReturn(
                MembershipState.CURRENT, MembershipState.WITHDRAWN, MembershipState.NO_CURRENT_MEMBERSHIP);
        when(assignments.recipientContextForExam(11L, 31L)).thenReturn(
                Optional.of(new RecipientContext(false, List.of(51L))),
                Optional.of(new RecipientContext(true, List.of(51L))),
                Optional.empty());

        var newlyEnrolled = lookup(QUERY, owner);
        assertThat(evidence(newlyEnrolled)).isEqualTo(new AssignmentRecipientEligibilityEvidence(
                AssignmentEligibilityOutcome.FOUND, ASSIGNMENT, STUDENT, CLASS, true, false));
        assertThat(reader.render(newlyEnrolled)).contains("현재 수강 중", "포함되어 있지 않습니다");
        var withdrawn = lookup(QUERY, owner);
        assertThat(evidence(withdrawn)).isEqualTo(new AssignmentRecipientEligibilityEvidence(
                AssignmentEligibilityOutcome.FOUND, ASSIGNMENT, STUDENT, CLASS, false, true));
        assertThat(reader.render(withdrawn)).contains("현재 수강하는 기록은 없습니다", "포함되어 있습니다");
        assertThat(evidence(lookup(QUERY, owner)).outcome()).isEqualTo(AssignmentEligibilityOutcome.NOT_FOUND);
    }

    private void seedClassAndAssignment() {
        when(accounts.getActiveUserRole(ACTOR)).thenReturn(Optional.of("OWNER"));
        when(exams.findPurposeExams(ASSIGNMENT, ExamPurpose.ASSIGNMENT)).thenReturn(List.of(LINKED_EXAM));
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(
                new ChatbotClassMatches(List.of(new ChatbotClassMatch(51L, CLASS, null, null)), 1));
    }

    private Result lookup(AssignmentRecipientEligibility query, AccessScope scope) {
        return reader.read(new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), POPULATION, scope.stamp()), scope);
    }

    private void ambiguous(Result result) {
        assertThat(evidence(result).outcome()).isEqualTo(AssignmentEligibilityOutcome.AMBIGUOUS);
        assertThat(result.complete()).isFalse();
        assertThat(reader.render(result)).contains("여러 개");
    }

    private static AssignmentRecipientEligibilityEvidence evidence(Result result) {
        return (AssignmentRecipientEligibilityEvidence) result.values();
    }

    private static AccessScope scope(String role, boolean complete) {
        return new AccessScope(7L, ACTOR, role, List.of(), List.of(), complete);
    }
}
