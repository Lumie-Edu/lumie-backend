package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import com.lumie.ai.adapter.out.academy.SemanticActiveStudentsReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.student.api.StudentService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SemanticActiveStudentsReaderTest {
    private final StudentService students=mock(StudentService.class);
    private final SemanticActiveStudentsReader reader=new SemanticActiveStudentsReader(students);
    private final SemanticQuery query=new SemanticQuery.ActiveCount(true);
    private ResolvedPlan plan(AccessScope scope) { return new ResolvedPlan(UUID.randomUUID(),0,query,List.of(),"active_students",scope.stamp()); }
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void ownerGetsTheOfficialActiveCountForTheAuthenticatedTenant() {
        TenantContextHolder.setTenant("synthetic-a"); TenantContextHolder.setTenantId(7L);
        var scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
        when(students.countActiveStudents("synthetic-a")).thenReturn(3L);
        var result=reader.read(plan(scope),scope);
        assertThat(result.values()).isEqualTo(new Count(3));
        assertThat(result.metric()).isEqualTo("students.active_count");
        assertThat(reader.render(result)).contains("3명");
        verify(students).countActiveStudents("synthetic-a");
    }
    @Test void instructorNeverReceivesTheAcademyWideCount() {
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(21L),List.of(111L,112L),true);
        var result=reader.read(plan(scope),scope);
        assertThat(result.values()).isEqualTo(new Count(2));
        assertThat(reader.render(result)).contains("담당","2명");
        verifyNoInteractions(students);
    }
    @Test void partialAuthorizationPopulationIsRenderedAsPartial() {
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(21L),List.of(111L),false);
        var result=reader.read(plan(scope),scope);
        assertThat(result.complete()).isFalse();
        assertThat(reader.render(result)).contains("확인된 범위");
    }
}
