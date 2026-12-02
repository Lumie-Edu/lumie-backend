package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticRequestScopeReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Binding;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.ai.application.dto.response.SemanticConversationState.PendingSlot;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticConversationState.Resource;
import com.lumie.ai.application.dto.response.SemanticConversationState.Slot;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.Identified;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.common.exception.BusinessException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SemanticRequestScopeReaderTest {
    private final SemanticRequestScopeReader reader = new SemanticRequestScopeReader();
    private final AccessScope instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(11L), List.of(21L), true);

    @Test
    void automaticWeeklyAnalysisReturnsRequirementsAndDoesNotClaimRegistration() {
        var query = new SemanticQuery.WeeklyAnalysisRequirements(4);
        var prepared = reader.prepare(query, 0, instructor, SemanticConversationState.empty(0));
        assertThat(prepared.resolution()).isEqualTo(Resolution.READY);
        assertThat(prepared.resources()).isEmpty();
        var result = reader.read(plan(query, prepared.population(), List.of()), instructor);
        assertThat(result.values()).isEqualTo(new Identified("목요일", "weekly_analysis_requirements",
                List.of("분석 대상", "실행 시각", "전달 채널")));
        assertThat(reader.render(result)).contains("매주 목요일", "등록하지 않았습니다", "전달 채널");
    }

    @Test
    void undefinedSummaryScopeDoesNotReturnGradesOrSubmissionStatistics() {
        var query = new SemanticQuery.SummaryScopeRequirements();
        var prepared = reader.prepare(query, 0, instructor, SemanticConversationState.empty(0));
        assertThat(prepared.resolution()).isEqualTo(Resolution.READY);
        var result = reader.read(plan(query, prepared.population(), List.of()), instructor);
        assertThat(((Identified) result.values()).details()).containsExactly(
                "성적 조회 대상", "제출 현황을 확인할 과제", "조회 기간");
        assertThat(reader.render(result)).contains("학생 이름", "과제 이름", "날짜");
    }

    @Test
    void policyPlansRejectAnUnrelatedExamBindingAndStudentRole() {
        var query = new SemanticQuery.SummaryScopeRequirements();
        var student = new AccessScope(7L, 41L, "STUDENT", List.of(), List.of(), true);
        var state = SemanticConversationState.empty(0);
        assertThat(reader.prepare(query, 0, student, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> reader.read(plan(query, "summary_scope_requirements", List.of()), student))
                .isInstanceOf(BusinessException.class);
        var exam = new Binding(new PendingSlot(0, Slot.EXAM, 0), new Resource(Kind.EXAM, 71L, "시험", List.of()));
        assertThatThrownBy(() -> reader.read(plan(query, "summary_scope_requirements", List.of(exam)), instructor))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> reader.read(plan(query, "weekly_analysis_requirements", List.of()), instructor))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> reader.prepare(new SemanticQuery.ActiveCount(true), 0, instructor, state))
                .isInstanceOf(BusinessException.class);
    }

    private ResolvedPlan plan(SemanticQuery query, String population, List<Binding> references) {
        return new ResolvedPlan(UUID.randomUUID(), 0, query, references, population, instructor.stamp());
    }
}
