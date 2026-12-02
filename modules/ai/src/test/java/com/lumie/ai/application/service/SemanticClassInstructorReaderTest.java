package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticClassInstructorReader;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassInstructor;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassInstructorEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassInstructorOutcome;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.exception.BusinessException;
import com.lumie.staff.api.StaffService;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticClassInstructorReaderTest {
    private final ClassService classes = mock(ClassService.class);
    private final StaffService staff = mock(StaffService.class);
    private final AuthService accounts = mock(AuthService.class);
    private final SemanticClassInstructorReader reader = new SemanticClassInstructorReader(classes, staff, accounts);
    private final AccessScope owner = new AccessScope(7, 41, "OWNER", List.of(), List.of(), true);

    @Test
    void readsOnlyTheCurrentAssignmentThenAccountIdThenName() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(classes.findCurrentTeacherIdsByExactClassName("C4")).thenReturn(List.of(101L));
        when(staff.findAccountIdByStaffId(101L)).thenReturn(Optional.of(201L));
        when(accounts.getUserDisplayName(201L)).thenReturn(Optional.of("박채움"));

        var result = reader.read(plan(), owner);

        var chain = inOrder(accounts, classes, staff);
        chain.verify(accounts).getActiveUserRole(41L);
        chain.verify(classes).findCurrentTeacherIdsByExactClassName("C4");
        chain.verify(staff).findAccountIdByStaffId(101L);
        chain.verify(accounts).getUserDisplayName(201L);
        chain.verifyNoMoreInteractions();
        assertThat(result.values()).isEqualTo(new ClassInstructorEvidence(ClassInstructorOutcome.FOUND, "박채움"));
    }

    @Test
    void stopsAtClassForMissingUnassignedOrAmbiguousMatches() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(classes.findCurrentTeacherIdsByExactClassName("C4")).thenReturn(
                List.of(), Collections.singletonList(null), List.of(101L, 102L));

        assertThat(reader.read(plan(), owner).values())
                .isEqualTo(new ClassInstructorEvidence(ClassInstructorOutcome.CLASS_NOT_FOUND, null));
        assertThat(reader.read(plan(), owner).values())
                .isEqualTo(new ClassInstructorEvidence(ClassInstructorOutcome.UNASSIGNED, null));
        assertThat(reader.read(plan(), owner).values())
                .isEqualTo(new ClassInstructorEvidence(ClassInstructorOutcome.AMBIGUOUS, null));
        verifyNoInteractions(staff);
    }

    @Test
    void doesNotReadBusinessDataIfActorRoleChanged() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));

        assertThatThrownBy(() -> reader.read(plan(), owner)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(classes, staff);
    }

    private ResolvedPlan plan() {
        return new ResolvedPlan(UUID.randomUUID(), 0, new ClassInstructor("C4"), List.of(),
                "current_class_instructor", owner.stamp());
    }
}
