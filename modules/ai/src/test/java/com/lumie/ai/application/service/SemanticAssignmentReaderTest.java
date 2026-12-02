package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.lumie.ai.adapter.out.academy.SemanticAssignmentReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.student.api.StudentService;
import com.lumie.common.tenant.TenantContextHolder;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SemanticAssignmentReaderTest {
    private final AssignmentService assignments=mock(AssignmentService.class);
    private final StudentService students=mock(StudentService.class);
    private final SemanticAssignmentReader reader=new SemanticAssignmentReader(assignments,students,new SemanticReferenceResolver());
    private final AccessScope owner=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private ResolvedPlan plan(boolean include,AccessScope scope) {
        TenantContextHolder.setTenant("synthetic-a");TenantContextHolder.setTenantId(7L);
        var query=new SemanticQuery.SubmissionStatistics(new SemanticQuery.Target("가상 과제",false),include);
        var ref=new Binding(new PendingSlot(0,Slot.ASSIGNMENT,0),new Resource(Kind.ASSIGNMENT,601,"가상 과제",List.of()));
        when(assignments.getAssistantAssignment("synthetic-a",601L,scope.role().equals("INSTRUCTOR")?scope.classIds():null,
                scope.role().equals("INSTRUCTOR")?scope.studentIds():null)).thenReturn(Optional.of(new AssignmentService.AssistantAssignmentDescriptor(601L,"가상 과제",List.of(301L),"2026-12-31",null)));
        return new ResolvedPlan(UUID.randomUUID(),0,query,List.of(ref),"assignment_recipients",scope.stamp());
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    @Test void officialFrozenRosterProducesThreeOfFourAndDoesNotFetchUnrequestedNames() {
        var plan=plan(false,owner);
        when(assignments.getAssistantSubmissionSummary("synthetic-a",601L,null)).thenReturn(new AssignmentService.AssistantSubmissionSummary(4,3,75.0,List.of(3L),List.of(1L,2L,3L,4L)));
        var result=reader.read(plan,owner);
        assertThat(result.values()).isEqualTo(new SubmissionStats(4,3,75.0,List.of()));
        assertThat(reader.render(result)).contains("3/4","75.0%");
        verifyNoInteractions(students);
    }
    @Test void emptyAudienceIsZeroOfZeroWithNoCalculatedPercentage() {
        var plan=plan(false,owner);
        when(assignments.getAssistantSubmissionSummary("synthetic-a",601L,null)).thenReturn(new AssignmentService.AssistantSubmissionSummary(0,0,null,List.of(),List.of()));
        var result=reader.read(plan,owner);
        assertThat(((SubmissionStats)result.values()).percentage()).isNull();
        assertThat(reader.render(result)).contains("0/0","산출 불가").doesNotContain("0.0%");
    }
    @Test void requestedNonSubmittersUseOnlyTheOriginalAudienceAndDiscardContacts() {
        var plan=plan(true,owner);
        when(assignments.getAssistantSubmissionSummary("synthetic-a",601L,null)).thenReturn(new AssignmentService.AssistantSubmissionSummary(4,3,75.0,List.of(3L),List.of(1L,2L,3L,4L)));
        when(students.getStudentsByIds("synthetic-a",List.of(3L))).thenReturn(new StudentService.StudentListData(List.of(
                new StudentService.StudentData(3L,103L,"미제출 학생","01000000000","01011111111",true,null,null)),1,0,1));
        var result=reader.read(plan,owner);
        assertThat(((SubmissionStats)result.values()).unsubmitted()).containsExactly(new StudentRow(3L,"미제출 학생",true));
        assertThat(reader.render(result)).contains("미제출 학생").doesNotContain("01000000000","01011111111");
    }
    @Test void teacherStatisticsCarryAnExplicitStudentRestriction() {
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(1L,3L),true);
        var plan=plan(false,scope);
        when(assignments.getAssistantSubmissionSummary("synthetic-a",601L,List.of(1L,3L))).thenReturn(new AssignmentService.AssistantSubmissionSummary(2,1,50.0,List.of(3L),List.of(1L,3L)));
        var result=reader.read(plan,scope);
        assertThat(result.values()).isEqualTo(new SubmissionStats(2,1,50.0,List.of()));
        verify(assignments,never()).getAssistantSubmissionSummary("synthetic-a",601L,null);
    }
    @Test void identityLookupReturnsMetadataWithoutReadingSubmissions() {
        TenantContextHolder.setTenant("synthetic-a");TenantContextHolder.setTenantId(7L);
        var query=new SemanticQuery.FindAssignment(new SemanticQuery.Target("가상 과제",false));
        var ref=new Binding(new PendingSlot(0,Slot.ASSIGNMENT,0),new Resource(Kind.ASSIGNMENT,601,"가상 과제",List.of()));
        when(assignments.getAssistantAssignment("synthetic-a",601L,null,null)).thenReturn(Optional.of(
                new AssignmentService.AssistantAssignmentDescriptor(601L,"가상 과제",List.of(301L),"2026-12-31",null)));
        var plan=new ResolvedPlan(UUID.randomUUID(),0,query,List.of(ref),"assignment_identity",owner.stamp());
        var result=reader.read(plan,owner);
        assertThat(((Identified)result.values()).name()).isEqualTo("가상 과제");
        verify(assignments,never()).getAssistantSubmissionSummary(anyString(),anyLong(),any());
        verifyNoInteractions(students);
    }
    @Test void identityReadCannotUseADifferentAssignmentAfterAuthorization() {
        var base=plan(false,owner);var query=new SemanticQuery.FindAssignment(new SemanticQuery.Target("가상 과제",false));
        var identity=new ResolvedPlan(base.id(),0,query,base.resources(),"assignment_identity",owner.stamp());
        when(assignments.getAssistantAssignment("synthetic-a",601L,null,null)).thenReturn(
                Optional.of(new AssignmentService.AssistantAssignmentDescriptor(601L,"가상 과제",List.of(),null,null)),
                Optional.of(new AssignmentService.AssistantAssignmentDescriptor(999L,"unrelated",List.of(),null,null)));
        assertThatThrownBy(() -> reader.read(identity,owner)).isInstanceOf(com.lumie.common.exception.BusinessException.class);
        verify(assignments,never()).getAssistantSubmissionSummary(anyString(),anyLong(),any());
    }

}
