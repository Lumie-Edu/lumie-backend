package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.exception.BusinessException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SemanticAuthorizationTest {
    private final AuthService auth=mock(AuthService.class);
    private final StaffService staff=mock(StaffService.class);
    private final ClassService classes=mock(ClassService.class);
    private final StudentService students=mock(StudentService.class);
    private final SemanticAuthorizationService policy=new SemanticAuthorizationService(auth,staff,classes,students);

    private void role(String value) {
        TenantContextHolder.setTenant("synthetic-a"); TenantContextHolder.setTenantId(7L);
        when(auth.getActiveUserRole(41L)).thenReturn(Optional.of(value));
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void ownerAuthorityComesFromCurrentAccountAndAuthenticatedTenant() {
        role("OWNER");
        var scope=policy.current(41L);
        assertThat(scope.role()).isEqualTo("OWNER");
        assertThat(scope.tenantId()).isEqualTo(7);
        assertThat(scope.actorId()).isEqualTo(41);
        verifyNoInteractions(staff,classes,students);
    }
    @Test void inactiveManagerCannotReadEvenWithOldManagerRole() {
        role("MANAGER");
        when(staff.findActiveStaffIdByUserId("synthetic-a",41L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> policy.current(41L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(classes,students);
    }
    @Test void studentCannotBecomeStaffByClaimingAStudentMetric() {
        role("STUDENT");
        assertThatThrownBy(() -> policy.current(41L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(staff,classes,students);
    }
    @Test void disabledOwnerCannotUseAnOldStoredRole() {
        role("OWNER");
        when(auth.getActiveUserRole(41L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> policy.current(41L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(staff,classes,students);
    }
    @Test void instructorUsesStaffIdentityAndDistinctActiveCurrentStudentsOnly() {
        role("INSTRUCTOR");
        when(staff.findActiveStaffIdByUserId("synthetic-a",41L)).thenReturn(Optional.of(403L));
        when(classes.findAssistantAssignedClassIds(403L,1001)).thenReturn(List.of(21L,22L));
        when(classes.getAssistantCurrentCohort("synthetic-a",List.of(21L,22L),null)).thenReturn(new ClassService.CurrentStudentCohort(List.of(111L,112L,113L),3));
        when(students.findActiveAssistantIdentitiesByStudentIds(List.of(111L,112L,113L))).thenReturn(List.of(
                new StudentService.ActiveStudentIdentity(111L,211L),new StudentService.ActiveStudentIdentity(112L,212L)));
        var scope=policy.current(41L);
        assertThat(scope.classIds()).containsExactly(21L,22L);
        assertThat(scope.studentIds()).containsExactly(111L,112L);
        assertThat(scope.complete()).isTrue();
        verify(classes,never()).findAssistantAssignedClassIds(41L,1001);
        verify(students,never()).countActiveStudents(anyString());
    }

    @Test void aBoundedThousandClassScopeUsesOneCurrentCohortQueryAndRemainsPartial() {
        role("INSTRUCTOR");
        when(staff.findActiveStaffIdByUserId("synthetic-a",41L)).thenReturn(Optional.of(403L));
        var ids=java.util.stream.LongStream.rangeClosed(1,1000).boxed().toList();
        var confirmed=java.util.stream.LongStream.rangeClosed(111,130).boxed().toList();
        when(classes.findAssistantAssignedClassIds(403L,1001)).thenReturn(
                java.util.stream.LongStream.rangeClosed(1,1001).boxed().toList());
        when(classes.getAssistantCurrentCohort("synthetic-a",ids,null)).thenReturn(new ClassService.CurrentStudentCohort(confirmed,20));
        when(students.findActiveAssistantIdentitiesByStudentIds(confirmed)).thenReturn(confirmed.stream()
                .map(id -> new StudentService.ActiveStudentIdentity(id,id)).toList());
        var scope=policy.current(41L);
        assertThat(scope.classIds()).containsExactlyElementsOf(ids);
        assertThat(scope.studentIds()).containsExactlyElementsOf(confirmed);
        assertThat(scope.complete()).isFalse();
        verify(classes).findAssistantAssignedClassIds(403L,1001);
        verify(classes).getAssistantCurrentCohort("synthetic-a",ids,null);
        verify(classes,never()).getEnrolledStudentIds(anyString(),anyLong(),anyLong());
        verify(students,never()).countActiveStudents(anyString());
    }

    @Test void instructorAccountValidationDoesNotEnumerateClassOrStudentPopulation() {
        role("INSTRUCTOR");
        when(staff.findActiveStaffIdByUserId("synthetic-a",41L)).thenReturn(Optional.of(403L));
        policy.requireActiveActor(41L);
        verify(staff).findActiveStaffIdByUserId("synthetic-a",41L);
        verifyNoMoreInteractions(staff);
        verifyNoInteractions(classes,students);
    }
    @Test void tenantPrincipalAuthorityDoesNotEnumerateClassOrStudentPopulation() {
        role("INSTRUCTOR");
        when(staff.findActiveStaffIdByUserId("synthetic-a",41L)).thenReturn(Optional.of(403L));
        assertThat(policy.currentPrincipal(41L))
                .isEqualTo(new com.lumie.ai.application.dto.response.SemanticExecution.AccessScope(
                        7L, 41L, "INSTRUCTOR", List.of(), List.of(), true));
        verify(staff).findActiveStaffIdByUserId("synthetic-a",41L);
        verifyNoInteractions(classes, students);
    }

    @Test void noReadAccountValidationStillRejectsADisabledOwner() {
        role("OWNER");
        when(auth.getActiveUserRole(41L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> policy.requireActiveActor(41L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(staff,classes,students);
    }
    @Test void instructorWithoutAssignedClassesHasAnEmptyCompleteScope() {
        role("INSTRUCTOR");
        when(staff.findActiveStaffIdByUserId("synthetic-a",41L)).thenReturn(Optional.of(403L));
        when(classes.findAssistantAssignedClassIds(403L,1001)).thenReturn(List.of());
        var scope=policy.current(41L);
        assertThat(scope.classIds()).isEmpty();assertThat(scope.studentIds()).isEmpty();assertThat(scope.complete()).isTrue();
        verify(classes,never()).getAssistantCurrentCohort(anyString(),anyList(),any());verifyNoInteractions(students);
    }
    @Test void anAssignedEmptyClassDoesNotBecomeAnUnrestrictedStudentRead() {
        role("INSTRUCTOR");
        when(staff.findActiveStaffIdByUserId("synthetic-a",41L)).thenReturn(Optional.of(403L));
        when(classes.findAssistantAssignedClassIds(403L,1001)).thenReturn(List.of(21L));
        when(classes.getAssistantCurrentCohort("synthetic-a",List.of(21L),null)).thenReturn(new ClassService.CurrentStudentCohort(List.of(),0));
        var scope=policy.current(41L);
        assertThat(scope.classIds()).containsExactly(21L);assertThat(scope.studentIds()).isEmpty();assertThat(scope.complete()).isTrue();
        verifyNoInteractions(students);
    }
    @Test void aRoleWithoutAnActiveStaffProfileDoesNotEnumerateResources() {
        for (String role:List.of("MANAGER","INSTRUCTOR")) {
            role(role);when(staff.findActiveStaffIdByUserId("synthetic-a",41L)).thenReturn(Optional.empty());
            assertThatThrownBy(() -> policy.current(41L)).isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(classes,students);
    }
}
