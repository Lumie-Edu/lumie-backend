package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.lumie.ai.adapter.out.academy.SemanticActiveStudentsReader;
import com.lumie.ai.adapter.out.academy.SemanticExamReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamService;
import com.lumie.student.api.StudentService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SemanticCanonicalAuthorizationTest {
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void historicalExamAuthorizationNeedsOnlyCanonicalIdsAndFreshVisibility() {
        TenantContextHolder.setTenant("synthetic-a");TenantContextHolder.setTenantId(7L);
        var exams=mock(ExamService.class);
        var classes=mock(ClassService.class);
        var resolver=new SemanticReferenceResolver();
        var reader=new SemanticExamReader(exams,classes,new SemanticClassTargets(classes,resolver),resolver);
        var query=new SemanticQuery.FindExam(null);
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(111L),true);
        var refs=List.of(new CanonicalReference(Kind.EXAM,501));
        var descriptor=new ExamService.AssistantExamDescriptor(501L,"display name never needed by proof","GRADED",null);
        when(exams.getAssistantExam("synthetic-a",501L,List.of(111L))).thenReturn(Optional.of(descriptor));
        assertThat(reader.authorizeCanonical(query,"exam_identity",refs,scope)).isTrue();
        assertThat(reader.authorizeCanonical(query,"wrong_population",refs,scope)).isFalse();
        assertThat(reader.authorizeCanonical(query,"exam_identity",List.of(),scope)).isFalse();
        when(exams.getAssistantExam("synthetic-a",501L,List.of(111L))).thenReturn(Optional.empty());
        assertThat(reader.authorizeCanonical(query,"exam_identity",refs,scope)).isFalse();
        verify(exams,never()).summarizeAssistantExam(anyString(),anyLong(),any(),any());
    }

    @Test void anAggregateCannotAcquireAnUnrelatedResourceThroughItsOutputProof() {
        var students=mock(StudentService.class);
        var reader=new SemanticActiveStudentsReader(students);
        var scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
        var query=new SemanticQuery.ActiveCount(true);
        assertThat(reader.authorizeCanonical(query,"active_students",List.of(),scope)).isTrue();
        assertThat(reader.authorizeCanonical(query,"active_students",List.of(new CanonicalReference(Kind.STUDENT,111)),scope)).isFalse();
        verifyNoInteractions(students);
    }
}
