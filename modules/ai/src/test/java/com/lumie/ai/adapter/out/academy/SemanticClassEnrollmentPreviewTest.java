package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery.ActiveCount;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassEnrollmentPreview;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.service.ClassEnrollmentTargets;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassEnrollmentApprovalService;
import com.lumie.classroom.api.ClassEnrollmentApprovalService.ClassTarget;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.ActiveStudentIdentity;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticClassEnrollmentPreviewTest {
    private static final String POPULATION = "class_enrollment_preview";
    private static final String STUDENT = "가상 학생";
    private static final String CLASS = "A반";
    private static final ClassEnrollmentPreview QUERY = new ClassEnrollmentPreview(STUDENT, CLASS);
    private static final ActiveStudentIdentity ACTIVE = new ActiveStudentIdentity(31L, 21L);
    private static final ClassTarget CLASSROOM = new ClassTarget(51L, 9L, CLASS);
    private final AccessScope owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
    private final AuthService accounts = mock(AuthService.class);
    private final StudentService students = mock(StudentService.class);
    private final ClassEnrollmentApprovalService classes = mock(ClassEnrollmentApprovalService.class);
    private final SemanticClassEnrollmentReader reader =
            new SemanticClassEnrollmentReader(accounts, new ClassEnrollmentTargets(accounts, students, classes));

    @Test
    void stalePrincipalAndMissingInputsDoNotStartEnrollmentResolution() {
        var current = SemanticConversationState.empty(0);
        assertThat(reader.prepare(QUERY, 0, owner, current).resolution()).isEqualTo(Resolution.READY);
        var instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(), List.of(), true);
        assertThat(reader.prepare(QUERY, 0, instructor, current).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> reader.prepare(new ActiveCount(true), 0, owner, current)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.prepare(new ClassEnrollmentPreview(null, CLASS), 0, owner, current))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.prepare(new ClassEnrollmentPreview(STUDENT, null), 0, owner, current))
                .isInstanceOf(AiException.class);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        assertThatThrownBy(this::preview).isInstanceOf(AiException.class);
        verifyNoInteractions(classes, students);
        verify(accounts, never()).findAccountIdsByDisplayName(STUDENT, 1001);
    }

    @Test
    void refusesOverflowAndMultipleActiveIdentitiesBeforeReadingTheClass() {
        authorize();
        assertUnavailable(ClassEnrollmentOutcome.STUDENT_NOT_FOUND, "재원 학생을 찾지 못했습니다");
        when(accounts.findAccountIdsByDisplayName(STUDENT, 1001))
                .thenReturn(LongStream.rangeClosed(1, 1001).boxed().toList());
        assertUnavailable(ClassEnrollmentOutcome.AMBIGUOUS, "등록 대상을 확정할 수 없습니다");
        verifyNoInteractions(students);
        when(accounts.findAccountIdsByDisplayName(STUDENT, 1001)).thenReturn(List.of(21L, 22L));
        when(students.findActiveChatbotIdentitiesByAccountIds(List.of(21L, 22L), null, 2))
                .thenReturn(List.of(), List.of(ACTIVE, new ActiveStudentIdentity(32L, 22L)));
        assertUnavailable(ClassEnrollmentOutcome.STUDENT_NOT_FOUND, "재원 학생을 찾지 못했습니다");
        assertUnavailable(ClassEnrollmentOutcome.AMBIGUOUS, "등록 대상을 확정할 수 없습니다");
        verifyNoInteractions(classes);
    }

    @Test
    void sealsOnlyTheUniqueCurrentClassAndDoesNotEnrollUntilConfirmation() {
        authorize();
        when(accounts.findAccountIdsByDisplayName(STUDENT, 1001)).thenReturn(List.of(21L));
        when(students.findActiveChatbotIdentitiesByAccountIds(List.of(21L), null, 2)).thenReturn(List.of(ACTIVE));
        assertUnavailable(ClassEnrollmentOutcome.CLASS_NOT_FOUND, "수업을 찾지 못했습니다");
        when(classes.findExactClassTargets(CLASS)).thenReturn(List.of(CLASSROOM, new ClassTarget(52L, 1L, CLASS)));
        assertUnavailable(ClassEnrollmentOutcome.AMBIGUOUS, "등록 대상을 확정할 수 없습니다");
        when(classes.findExactClassTargets(CLASS)).thenReturn(List.of(CLASSROOM));
        when(classes.hasEnrollment(51L, 31L)).thenReturn(true, false);
        assertUnavailable(ClassEnrollmentOutcome.ALREADY_REGISTERED, "이미 수강 기록이 있습니다");

        var result = preview();
        assertThat(result.values()).isEqualTo(new ClassEnrollmentEvidence(
                ClassEnrollmentOutcome.READY, STUDENT, CLASS, new EnrollmentTarget(21L, 31L, CLASSROOM)));
        assertThat(result.complete()).isTrue();
        assertThat(reader.render(result)).contains("수강 등록할 준비");
        verify(classes, never()).enrollConfirmed(any(), anyLong());
    }

    private void authorize() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
    }

    private Result preview() {
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, QUERY, List.of(), POPULATION, owner.stamp());
        return reader.read(plan, owner);
    }

    private void assertUnavailable(ClassEnrollmentOutcome expected, String explanation) {
        var result = preview();
        assertThat(result.complete()).isFalse();
        assertThat(result.values()).isEqualTo(new ClassEnrollmentEvidence(expected, null, null, null));
        assertThat(reader.render(result)).contains(explanation);
    }
}
