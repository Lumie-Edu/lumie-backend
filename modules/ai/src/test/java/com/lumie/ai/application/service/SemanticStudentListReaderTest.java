package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.lumie.ai.adapter.out.academy.SemanticStudentListReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.student.api.StudentService;
import com.lumie.auth.api.AuthService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SemanticStudentListReaderTest {
    private final StudentService students=mock(StudentService.class);
    private final AuthService accounts=mock(AuthService.class);
    private final SemanticStudentListReader reader=new SemanticStudentListReader(students,accounts,2);
    private final AccessScope owner=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private ResolvedPlan plan(AccessScope scope) {
        TenantContextHolder.setTenant("synthetic-a"); TenantContextHolder.setTenantId(7L);
        return new ResolvedPlan(UUID.randomUUID(),0,new SemanticQuery.ActiveList(true,0),List.of(),"active_students",scope.stamp());
    }
    private StudentService.ActiveStudentIdentity row(long id) { return new StudentService.ActiveStudentIdentity(id,100+id); }
    @BeforeEach void authorize() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void combinesBothOfficialPagesWithoutMergingDifferentStudentsWithTheSameName() {
        when(students.pageActiveAssistantIdentities(0,2)).thenReturn(new StudentService.ActiveStudentIdentityPage(List.of(
                row(1),row(2)),3,0,2,true));
        when(students.pageActiveAssistantIdentities(1,2)).thenReturn(new StudentService.ActiveStudentIdentityPage(List.of(row(3)),3,1,2,false));
        when(accounts.getUserDisplayNames(List.of(101L,102L,103L))).thenReturn(Map.of(101L,"김민준",102L,"김민준",103L,"셋째"));
        var result=reader.read(plan(owner),owner);
        var values=(Students)result.values();
        assertThat(values.students()).extracting(StudentRow::id).containsExactly(1L,2L,3L);
        assertThat(values.totalCount()).isEqualTo(3);
        assertThat(result.complete()).isTrue();
        assertThat(reader.render(result)).contains("김민준, 김민준, 셋째","3명");
        var reads = inOrder(students, accounts);
        reads.verify(students).pageActiveAssistantIdentities(0,2);
        reads.verify(students).pageActiveAssistantIdentities(1,2);
        reads.verify(accounts).getUserDisplayNames(List.of(101L,102L,103L));
    }

    @Test void repeatedRowsAcrossPagesAreIncludedOnlyOnce() {
        when(students.pageActiveAssistantIdentities(0,2)).thenReturn(new StudentService.ActiveStudentIdentityPage(List.of(row(1),row(2)),3,0,2,true));
        when(students.pageActiveAssistantIdentities(1,2)).thenReturn(new StudentService.ActiveStudentIdentityPage(List.of(row(2),row(3)),3,1,2,false));
        assertThat(((Students)reader.read(plan(owner),owner).values()).students()).extracting(StudentRow::id).containsExactly(1L,2L,3L);
    }

    @Test void boundedReadDoesNotClaimToHaveReturnedTheWholePopulation() {
        for (int page=0;page<4;page++) when(students.pageActiveAssistantIdentities(page,2)).thenReturn(
                new StudentService.ActiveStudentIdentityPage(List.of(row(page*2+1),row(page*2+2)),9,page,2,true));
        var result=reader.read(plan(owner),owner);
        var values=(Students)result.values();
        assertThat(values.students()).hasSize(8);
        assertThat(values.truncated()).isTrue();
        assertThat(values.hasMore()).isTrue();
        assertThat(result.complete()).isFalse();
        assertThat(reader.render(result)).contains("일부","한도","조건","좁혀");
        verify(students,never()).pageActiveAssistantIdentities(4,2);
    }

    @Test void inconsistentTerminalPopulationIsNotRenderedAsComplete() {
        when(students.pageActiveAssistantIdentities(0,2)).thenReturn(new StudentService.ActiveStudentIdentityPage(List.of(row(1)),2,0,2,false));
        assertThatThrownBy(() -> reader.read(plan(owner),owner)).isInstanceOf(BusinessException.class);
    }

    @Test void instructorListsOnlyItsAuthorizedCohort() {
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(21L),List.of(1L,2L),true);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        when(students.findActiveAssistantIdentitiesByStudentIds(List.of(1L,2L))).thenReturn(List.of(row(2),row(1)));
        var result=reader.read(plan(scope),scope);
        assertThat(((Students)result.values()).students()).extracting(StudentRow::id).containsExactly(1L,2L);
        verify(students,never()).pageActiveAssistantIdentities(anyInt(),anyInt());
    }

    @Test void outOfScopeRowsFromADomainAdapterAreRejected() {
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(21L),List.of(1L),true);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        when(students.findActiveAssistantIdentitiesByStudentIds(List.of(1L))).thenReturn(List.of(row(99)));
        assertThatThrownBy(() -> reader.read(plan(scope),scope)).isInstanceOf(BusinessException.class);
        verify(accounts,never()).getUserDisplayNames(any());
    }
}
