package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticExamAndQnaOverviewReader;
import com.lumie.ai.application.dto.request.SemanticQuery.ExamAndQnaOverview;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamOverviewOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamQnaOverviewEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.auth.api.AuthService;
import com.lumie.content.api.ContentChatbotService;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamChatbotService.ExamPurpose;
import com.lumie.exam.api.ExamChatbotService.ExamReference;
import com.lumie.exam.api.ExamChatbotService.OfficialAverage;
import com.lumie.common.exception.BusinessException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticExamAndQnaOverviewReaderTest {
    @Test
    void anUnknownExamDoesNotDiscardTheUnansweredQuestionCount() {
        var exams = mock(ExamChatbotService.class);
        var content = mock(ContentChatbotService.class);
        var accounts = mock(AuthService.class);
        var reader = new SemanticExamAndQnaOverviewReader(exams, content, accounts);
        var scope = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
        var query = new ExamAndQnaOverview("E7");
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), "exam_qna_overview", scope.stamp());
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(exams.findPurposeExams("E7", ExamPurpose.EXAM_MANAGEMENT)).thenReturn(List.of());
        when(content.unansweredCount(any())).thenReturn(3L);

        var result = reader.read(plan, scope);

        assertThat(result.values()).isEqualTo(new ExamQnaOverviewEvidence(
                ExamOverviewOutcome.NOT_FOUND, "E7", 0, null, 3));
        assertThat(reader.render(result)).contains("시험을 찾지 못했습니다", "미답변 질문은 3건");
    }

    @Test
    void independentQuestionCountSurvivesAmbiguousAndEmptyExams() {
        var exams = mock(ExamChatbotService.class);
        var content = mock(ContentChatbotService.class);
        var accounts = mock(AuthService.class);
        var reader = new SemanticExamAndQnaOverviewReader(exams, content, accounts);
        var owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
        var query = new ExamAndQnaOverview("기말고사");
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), "exam_qna_overview", owner.stamp());
        var exam = new ExamReference(17L, "기말고사", ExamPurpose.EXAM_MANAGEMENT);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(content.unansweredCount(any())).thenReturn(4L);
        when(exams.findPurposeExams("기말고사", ExamPurpose.EXAM_MANAGEMENT)).thenReturn(
                List.of(exam, new ExamReference(18L, "기말고사", ExamPurpose.EXAM_MANAGEMENT)),
                List.of(exam));
        var ambiguous = reader.read(plan, owner);
        assertThat(ambiguous.complete()).isFalse();
        assertThat(reader.render(ambiguous)).contains("시험이 여러 개", "미답변 질문은 4건");
        verify(exams, never()).officialAverage(17L);

        when(exams.officialAverage(17L)).thenReturn(
                new OfficialAverage(0, null), new OfficialAverage(2, new BigDecimal("81.5")));
        var empty = reader.read(plan, owner);
        assertThat(reader.render(empty)).contains("평균을 산정할 수 없습니다", "미답변 질문은 4건");
        assertThat(reader.render(empty)).doesNotContain("평균은 0");
        var found = reader.read(plan, owner);
        assertThat(found.values()).isEqualTo(new ExamQnaOverviewEvidence(
                ExamOverviewOutcome.AVAILABLE, "기말고사", 2, new BigDecimal("81.5"), 4));
        assertThat(reader.render(found)).contains("81.5점", "미답변 질문은 4건");
    }

    @Test
    void aRoleChangeStopsBothIndependentReads() {
        var exams = mock(ExamChatbotService.class);
        var content = mock(ContentChatbotService.class);
        var accounts = mock(AuthService.class);
        var reader = new SemanticExamAndQnaOverviewReader(exams, content, accounts);
        var owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
        var instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(21L), List.of(), true);
        var query = new ExamAndQnaOverview("기말고사");
        var state = SemanticConversationState.empty(0);
        assertThat(reader.prepare(query, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(reader.prepare(query, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> reader.prepare(new ExamAndQnaOverview(null), 0, owner, state))
                .isInstanceOf(BusinessException.class);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        var prepared = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), "exam_qna_overview", owner.stamp());
        assertThatThrownBy(() -> reader.read(prepared, owner)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(exams, content);
    }
}
