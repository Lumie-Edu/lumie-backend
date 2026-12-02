package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticUnenrolledStudentReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.application.dto.response.SemanticExecution.StudentRow;
import com.lumie.ai.application.dto.response.SemanticExecution.Students;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.ActiveStudentIdentity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticUnenrolledStudentReaderTest {
    private final StudentService students = mock(StudentService.class);
    private final ClassService classes = mock(ClassService.class);
    private final AuthService accounts = mock(AuthService.class);
    private final SemanticUnenrolledStudentReader reader = new SemanticUnenrolledStudentReader(students, classes, accounts, 1);
    private final AccessScope owner = new AccessScope(7, 41, "OWNER", List.of(), List.of(), true);

    @Test
    void namesOnlyTheDisplayedComplementAndMarksTruncation() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(students.findActiveChatbotIdentities(1001)).thenReturn(List.of(
                new ActiveStudentIdentity(1L, 11L), new ActiveStudentIdentity(2L, 12L), new ActiveStudentIdentity(3L, 13L)));
        when(classes.findCurrentlyEnrolledCandidates(List.of(1L, 2L, 3L))).thenReturn(List.of(2L));
        when(accounts.getUserDisplayNames(List.of(11L))).thenReturn(Map.of(11L, "첫 번째"));

        var result = reader.read(plan(owner), owner);

        assertThat(result.values()).isEqualTo(new Students(
                List.of(new StudentRow(1L, "첫 번째", true)), 2, 0, 0, 1, true, true));
        assertThat(result.complete()).isFalse();
        assertThat(reader.render(result)).contains("2명", "앞 1명만");
    }

    @Test
    void incompleteScopeOrRevokedRoleNeverReadsThePopulation() {
        var restricted = new AccessScope(7, 41, "INSTRUCTOR", List.of(2L), List.of(1L), true);
        assertThatThrownBy(() -> reader.read(plan(restricted), restricted)).isInstanceOf(AiException.class);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        assertThatThrownBy(() -> reader.read(plan(owner), owner)).isInstanceOf(AiException.class);
        verifyNoInteractions(students, classes);
    }

    @Test
    void aCandidateOverflowCannotProduceAConfirmedList() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(students.findActiveChatbotIdentities(1001))
                .thenReturn(java.util.Collections.nCopies(1001, new ActiveStudentIdentity(1L, 11L)));

        assertThatThrownBy(() -> reader.read(plan(owner), owner)).isInstanceOf(AiException.class);
        verifyNoInteractions(classes);
    }

    @Test
    void enrollmentForAnUnrequestedStudentInvalidatesTheComplementBeforeNameLookup() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(students.findActiveChatbotIdentities(1001)).thenReturn(List.of(new ActiveStudentIdentity(1L, 11L)));
        when(classes.findCurrentlyEnrolledCandidates(List.of(1L))).thenReturn(List.of(2L));
        assertThatThrownBy(() -> reader.read(plan(owner), owner)).isInstanceOf(AiException.class);
        verify(accounts, never()).getUserDisplayNames(anyCollection());
    }

    @Test
    void confirmedEmptyEnrollmentComplementDiffersFromANameThatCannotBeResolved() {
        var current = SemanticConversationState.empty(0);
        var query = plan(owner).query();
        var instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(21L), List.of(1L), true);
        assertThat(reader.prepare(query, 0, owner, current).resolution()).isEqualTo(Resolution.READY);
        assertThat(reader.prepare(query, 0, instructor, current).resolution()).isEqualTo(Resolution.LIMITED);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(students.findActiveChatbotIdentities(1001)).thenReturn(List.of(new ActiveStudentIdentity(1L, 11L)));
        when(classes.findCurrentlyEnrolledCandidates(List.of(1L))).thenReturn(List.of(1L), List.of());
        var empty = reader.read(plan(owner), owner);
        assertThat(empty.complete()).isTrue();
        assertThat(reader.render(empty)).endsWith("활성 학생 0명");
        var unknown = reader.read(plan(owner), owner);
        assertThat(unknown.complete()).isFalse();
        assertThat(reader.render(unknown)).contains("활성 학생 1명", "이름 미확인");
    }

    private static ResolvedPlan plan(AccessScope scope) {
        return new ResolvedPlan(UUID.randomUUID(), 0, new SemanticQuery.UnenrolledActiveStudents(true),
                List.of(), "active_students_without_current_enrollment", scope.stamp());
    }
}
