package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticStudentClassesReader;
import com.lumie.ai.application.dto.request.SemanticQuery.StudentClasses;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.application.dto.response.SemanticExecution.StudentClassList;
import com.lumie.ai.application.dto.response.SemanticExecution.StudentClassOutcome;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.exception.BusinessException;
import com.lumie.student.api.StudentService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticStudentClassesReaderTest {
    private final AuthService accounts = mock(AuthService.class);
    private final StudentService students = mock(StudentService.class);
    private final ClassService classes = mock(ClassService.class);
    private final SemanticStudentClassesReader reader = new SemanticStudentClassesReader(accounts, students, classes, 2);
    private final AccessScope owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
    private final StudentClasses query = new StudentClasses("가상학생");
    private final List<Long> accountIds = List.of(101L, 102L);

    @Test
    void passesOnlyIdentifiersBetweenDomainsAndReportsATruncatedList() {
        allowOwner();
        when(students.findActiveStudentIdsByAccountIds(accountIds, 2)).thenReturn(List.of(702L));
        when(classes.findCurrentClassNamesByStudentId(702L, 3)).thenReturn(List.of("A반", "B반", "C반"));

        var result = reader.read(plan(owner), owner);

        assertThat(result.values()).isEqualTo(
                new StudentClassList(StudentClassOutcome.FOUND, List.of("A반", "B반"), true));
        assertThat(result.complete()).isFalse();
        var chain = inOrder(accounts, students, classes);
        chain.verify(accounts).findAccountIdsByDisplayName("가상학생", 1001);
        chain.verify(students).findActiveStudentIdsByAccountIds(accountIds, 2);
        chain.verify(classes).findCurrentClassNamesByStudentId(702L, 3);
    }

    @Test
    void leavesClassUnreadWhenTheNameMatchesTwoActiveStudents() {
        allowOwner();
        when(students.findActiveStudentIdsByAccountIds(accountIds, 2)).thenReturn(List.of(701L, 702L));

        var result = reader.read(plan(owner), owner);

        assertThat(result.values()).isEqualTo(new StudentClassList(StudentClassOutcome.AMBIGUOUS, List.of(), false));
        assertThat(result.complete()).isFalse();
        verifyNoInteractions(classes);
    }

    @Test
    void reportsAnEmptyClassListForAnIdentifiedStudent() {
        allowOwner();
        when(students.findActiveStudentIdsByAccountIds(accountIds, 2)).thenReturn(List.of(702L));

        var result = reader.read(plan(owner), owner);

        assertThat(result.values()).isEqualTo(new StudentClassList(StudentClassOutcome.FOUND, List.of(), false));
        assertThat(result.complete()).isTrue();
        assertThat(reader.render(result)).isEqualTo("현재 수강 중인 수업이 없습니다.");
    }

    @Test
    void rejectsInstructorsBeforeResolvingStudentIdentity() {
        var instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(), List.of(), true);

        assertThatThrownBy(() -> reader.read(plan(instructor), instructor)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(accounts, students, classes);
    }

    private void allowOwner() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(accounts.findAccountIdsByDisplayName("가상학생", 1001)).thenReturn(accountIds);
    }

    private ResolvedPlan plan(AccessScope scope) {
        return new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), "current_classes_for_student", scope.stamp());
    }

    @Test
    void identityOverflowAndMissingActiveProfileCannotBecomeAClassList() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var list = List.of(101L, 102L);
        when(accounts.findAccountIdsByDisplayName("가상학생", 1001)).thenReturn(List.of(), LongStream.rangeClosed(1, 1001).boxed().toList(), list);
        var missingAccount = reader.read(plan(owner), owner);
        assertThat(reader.render(missingAccount)).contains("재원 학생을 찾지 못했습니다").doesNotContain("수업이 없습니다");
        var overflow = reader.read(plan(owner), owner);
        assertThat(overflow.complete()).isFalse();
        assertThat(reader.render(overflow)).contains("여러 명");
        verifyNoInteractions(students, classes);
        var inactiveProfile = reader.read(plan(owner), owner);
        assertThat(reader.render(inactiveProfile)).contains("재원 학생을 찾지 못했습니다");
        verifyNoInteractions(classes);
    }

    @Test
    void knownIdentityDistinguishesNoClassesFromAListThatHitTheLimit() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var list = List.of(101L, 102L);
        when(accounts.findAccountIdsByDisplayName("가상학생", 1001)).thenReturn(list);
        when(students.findActiveStudentIdsByAccountIds(list, 2)).thenReturn(List.of(702L));
        when(classes.findCurrentClassNamesByStudentId(702L, 3)).thenReturn(List.of(), List.of("A반", "B반", "C반"));
        var empty = reader.read(plan(owner), owner);
        assertThat(empty.complete()).isTrue();
        assertThat(reader.render(empty)).contains("현재 수강 중인 수업이 없습니다");
        var bounded = reader.read(plan(owner), owner);
        assertThat(bounded.complete()).isFalse();
        assertThat(reader.render(bounded)).contains("A반", "B반", "일부 수업만").doesNotContain("C반");
    }

    @Test
    void roleRevokedAfterPreparationStopsIdentityAndClassLookup() {
        var state = SemanticConversationState.empty(0);
        var instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(), List.of(), true);
        assertThat(reader.prepare(query, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(reader.prepare(query, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> reader.prepare(new StudentClasses(null), 0, owner, state))
                .isInstanceOf(BusinessException.class);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        assertThatThrownBy(() -> reader.read(plan(owner), owner)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(students, classes);
    }
}
