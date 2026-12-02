package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.lumie.ai.adapter.out.academy.SemanticExamReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.classroom.api.ClassService;
import com.lumie.exam.api.ExamService;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SemanticExamReaderTest {
    private final ExamService exams=mock(ExamService.class);
    private final ClassService classes=mock(ClassService.class);
    private final SemanticExamReader reader=new SemanticExamReader(exams,classes,new SemanticClassTargets(classes,new SemanticReferenceResolver()),new SemanticReferenceResolver());
    private final AccessScope owner=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private final ExamService.AssistantExamDescriptor exam=new ExamService.AssistantExamDescriptor(501L,"가상 시험","GRADED","2026-11-01T00:00:00Z");
    private Binding examRef() { return new Binding(new PendingSlot(0,Slot.EXAM,0),new Resource(Kind.EXAM,501,"가상 시험",List.of())); }
    private ResolvedPlan plan(SemanticQuery query,List<Binding> refs) {
        TenantContextHolder.setTenant("synthetic-a"); TenantContextHolder.setTenantId(7L);
        return new ResolvedPlan(UUID.randomUUID(),0,query,refs,query instanceof SemanticQuery.FindExam?"exam_identity":"official_exam_results",owner.stamp());
    }
    private void allowed() { when(exams.getAssistantExam("synthetic-a",501L,null)).thenReturn(Optional.of(exam)); }
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void exactNamesResolveBeforeAnyScoreRead() {
        TenantContextHolder.setTenant("synthetic-a");TenantContextHolder.setTenantId(7L);
        var query=new SemanticQuery.FindExam(new SemanticQuery.Target("가상 시험",false));
        when(exams.findExactAssistantExams("synthetic-a","가상 시험",null)).thenReturn(new ExamService.AssistantExamMatches(List.of(exam),1));
        var material=reader.prepare(query,0,owner,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query)));
        assertThat(material.resources()).extracting(ref -> ref.resource().id()).containsExactly(501L);
        verify(exams,never()).summarizeAssistantExam(anyString(),anyLong(),any(),any());
    }
    @Test void officialStatisticsArePassedThroughWithoutASecondCalculation() {
        var query=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("가상 시험",false),List.of(),null);
        var plan=plan(query,List.of(examRef()));allowed();
        when(exams.summarizeAssistantExam("synthetic-a",501L,null,null)).thenReturn(new ExamService.AssistantExamAggregate(501L,3,80.0,
                List.of(new ExamService.AssistantScoreBand("60-69",1,33.3),new ExamService.AssistantScoreBand("80-89",1,33.3),new ExamService.AssistantScoreBand("90-100",1,33.3)),List.of(1L,2L,3L),Instant.now().toString()));
        var result=reader.read(plan,owner);
        assertThat(((ExamStats)result.values()).averageScore()).isEqualTo(80);
        assertThat(reader.render(result)).contains("3명","80.00","60-69");
    }
    @Test void noParticipantsDoesNotBecomeAnAverageOfZero() {
        var query=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("가상 시험",false),List.of(),null);
        var plan=plan(query,List.of(examRef()));allowed();
        when(exams.summarizeAssistantExam("synthetic-a",501L,null,null)).thenReturn(new ExamService.AssistantExamAggregate(501L,0,null,List.of(),List.of(),Instant.now().toString()));
        var result=reader.read(plan,owner);
        assertThat(((ExamStats)result.values()).averageScore()).isNull();
        assertThat(reader.render(result)).contains("0명","산출 불가").doesNotContain("0.00점");
    }
    @Test void classScopeAndExclusiveThresholdAreBothSentToTheOfficialDomain() {
        var query=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("가상 시험",false),List.of(new SemanticQuery.Target("A반",false)),new SemanticQuery.ScorePredicate("lt",80));
        var classRef=new Binding(new PendingSlot(0,Slot.CLASS_SCOPE,0),new Resource(Kind.CLASS,301,"A반",List.of()));
        var plan=plan(query,List.of(examRef(),classRef));allowed();
        when(classes.getAssistantClass("synthetic-a",301L)).thenReturn(Optional.of(new ClassService.ClassData(301L,"A반",7L,403L,null,null)));
        when(classes.getAssistantCurrentCohort("synthetic-a",List.of(301L),null)).thenReturn(new ClassService.CurrentStudentCohort(List.of(1L,2L),2));
        when(exams.summarizeAssistantExam("synthetic-a",501L,List.of(1L,2L),80)).thenReturn(new ExamService.AssistantExamAggregate(501L,1,60.0,List.of(new ExamService.AssistantScoreBand("60-69",1,100)),List.of(1L),Instant.now().toString()));
        var result=reader.read(plan,owner);
        assertThat(result.authorization().classIds()).containsExactly(301L);
        assertThat(reader.render(result)).contains("A반","80점 미만","60.00");
    }
    @Test void teacherWithNoExamPermissionDoesNotReadItsGrades() {
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(1L),true);
        var query=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("다른 반 시험",false),List.of(),null);
        var plan=plan(query,List.of(examRef()));
        when(exams.getAssistantExam("synthetic-a",501L,List.of(1L))).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.read(plan,scope)).isInstanceOf(BusinessException.class);
        verify(exams,never()).summarizeAssistantExam(anyString(),anyLong(),any(),any());
    }
    @Test void namedExamOutsideTeacherVisibilityUsesLimitedWithoutUnrestrictedExistenceLookup() {
        TenantContextHolder.setTenant("synthetic-a");TenantContextHolder.setTenantId(7L);
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(1L),true);
        var query=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("다른 반 시험",false),List.of(),null);
        when(exams.findExactAssistantExams("synthetic-a","다른 반 시험",List.of(1L)))
                .thenReturn(new ExamService.AssistantExamMatches(List.of(),0));
        var material=reader.prepare(query,0,scope,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query)));
        assertThat(material.resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(material.resources()).isEmpty();
        verify(exams,never()).findExactAssistantExams(anyString(),anyString(),isNull());
        verify(exams,never()).summarizeAssistantExam(anyString(),anyLong(),any(),any());
    }
    @Test void identityReadCannotUseADifferentDescriptorAfterAuthorization() {
        var query=new SemanticQuery.FindExam(new SemanticQuery.Target("가상 시험",false));
        var plan=plan(query,List.of(examRef()));
        when(exams.getAssistantExam("synthetic-a",501L,null)).thenReturn(Optional.of(exam),
                Optional.of(new ExamService.AssistantExamDescriptor(999L,"unrelated",null,null)));
        assertThatThrownBy(() -> reader.read(plan,owner)).isInstanceOf(BusinessException.class);
        verify(exams,never()).summarizeAssistantExam(anyString(),anyLong(),any(),any());
    }

}
