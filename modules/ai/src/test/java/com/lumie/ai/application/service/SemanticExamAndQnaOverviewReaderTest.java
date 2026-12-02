package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticExamAndQnaOverviewReader;
import com.lumie.ai.application.dto.request.SemanticQuery.ExamAndQnaOverview;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamOverviewOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamQnaOverviewEvidence;
import com.lumie.auth.api.AuthService;
import com.lumie.content.api.ContentAssistantService;
import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.api.ExamAssistantService.ExamPurpose;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SemanticExamAndQnaOverviewReaderTest {
    @Test
    void anUnknownExamDoesNotDiscardTheUnansweredQuestionCount() {
        var exams = mock(ExamAssistantService.class);
        var content = mock(ContentAssistantService.class);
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
}
