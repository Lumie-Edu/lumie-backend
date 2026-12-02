package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticInstructorClassesReader;
import com.lumie.ai.application.dto.request.SemanticQuery.InstructorClasses;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.application.dto.response.SemanticExecution.InstructorClassList;
import com.lumie.ai.application.dto.response.SemanticExecution.InstructorClassOutcome;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.AssignedClass;
import com.lumie.common.exception.BusinessException;
import com.lumie.staff.api.StaffService;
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

class SemanticInstructorClassesReaderTest {
    private final AuthService accounts = mock(AuthService.class);
    private final StaffService staff = mock(StaffService.class);
    private final ClassService classes = mock(ClassService.class);
    private final SemanticInstructorClassesReader reader = new SemanticInstructorClassesReader(accounts, staff, classes, 2);
    private final AccessScope owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
    private final InstructorClasses query = new InstructorClasses("최강사");

    private ResolvedPlan plan(AccessScope scope) {
        return new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(),
                "classes_assigned_to_instructor", scope.stamp());
    }

    @Test
    void eachLookupReceivesOnlyItsPrecedingIdentifiers() {
        var accountsWithName = List.of(101L, 102L);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(accounts.findActiveAccountIdsByDisplayName("최강사", 21)).thenReturn(accountsWithName);
        when(staff.findActiveStaffIdsByUserIds(accountsWithName)).thenReturn(List.of(702L));
        when(classes.findChatbotClassesByTeacherId(702L, 3)).thenReturn(
                List.of(new AssignedClass(201L, "대수"), new AssignedClass(202L, "기하")));

        var result = reader.read(plan(owner), owner);

        assertThat(result.values()).isEqualTo(new InstructorClassList(
                InstructorClassOutcome.FOUND, List.of("대수", "기하"), false));
        assertThat(result.complete()).isTrue();
        assertThat(reader.render(result)).isEqualTo("담당 수업\n대수\n기하");
        var chain = inOrder(accounts, staff, classes);
        chain.verify(accounts).findActiveAccountIdsByDisplayName("최강사", 21);
        chain.verify(staff).findActiveStaffIdsByUserIds(accountsWithName);
        chain.verify(classes).findChatbotClassesByTeacherId(702L, 3);
    }

    @Test
    void twoEligibleInstructorsAreAmbiguousWithoutReadingAnyClasses() {
        var accountsWithName = List.of(101L, 102L);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(accounts.findActiveAccountIdsByDisplayName("최강사", 21)).thenReturn(accountsWithName);
        when(staff.findActiveStaffIdsByUserIds(accountsWithName)).thenReturn(List.of(701L, 702L));

        var result = reader.read(plan(owner), owner);

        assertThat(result.values()).isEqualTo(new InstructorClassList(
                InstructorClassOutcome.AMBIGUOUS, List.of(), false));
        assertThat(result.complete()).isFalse();
        verifyNoInteractions(classes);
    }

    @Test
    void missingAccountDoesNotReachStaffOrClass() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(accounts.findActiveAccountIdsByDisplayName("최강사", 21)).thenReturn(List.of());

        var result = reader.read(plan(owner), owner);

        assertThat(result.values()).isEqualTo(new InstructorClassList(
                InstructorClassOutcome.NOT_FOUND, List.of(), false));
        verifyNoInteractions(staff, classes);
    }

    @Test
    void unauthorisedRoleDoesNotResolveInstructorIdentity() {
        var instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(), List.of(), true);

        assertThatThrownBy(() -> reader.read(plan(instructor), instructor)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(accounts, staff, classes);
    }

    @Test
    void identityOverflowAndMissingActiveProfileCannotBecomeAClassList() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var list = List.of(101L, 102L);
        when(accounts.findActiveAccountIdsByDisplayName("최강사", 21)).thenReturn(List.of(), LongStream.rangeClosed(1, 21).boxed().toList(), list);
        var missingAccount = reader.read(plan(owner), owner);
        assertThat(reader.render(missingAccount)).contains("활성 강사를 찾지 못했습니다").doesNotContain("수업이 없습니다");
        var overflow = reader.read(plan(owner), owner);
        assertThat(overflow.complete()).isFalse();
        assertThat(reader.render(overflow)).contains("여러 명");
        verifyNoInteractions(staff, classes);
        var inactiveProfile = reader.read(plan(owner), owner);
        assertThat(reader.render(inactiveProfile)).contains("활성 강사를 찾지 못했습니다");
        verifyNoInteractions(classes);
    }

    @Test
    void knownIdentityDistinguishesNoClassesFromAListThatHitTheLimit() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var list = List.of(101L, 102L);
        when(accounts.findActiveAccountIdsByDisplayName("최강사", 21)).thenReturn(list);
        when(staff.findActiveStaffIdsByUserIds(list)).thenReturn(List.of(702L));
        when(classes.findChatbotClassesByTeacherId(702L, 3)).thenReturn(List.of(), List.of(new AssignedClass(201L, "A반"), new AssignedClass(202L, "B반"), new AssignedClass(203L, "C반")));
        var empty = reader.read(plan(owner), owner);
        assertThat(empty.complete()).isTrue();
        assertThat(reader.render(empty)).contains("현재 담당 수업이 없습니다");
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
        assertThatThrownBy(() -> reader.prepare(new InstructorClasses(null), 0, owner, state))
                .isInstanceOf(BusinessException.class);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        assertThatThrownBy(() -> reader.read(plan(owner), owner)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(staff, classes);
    }
}
