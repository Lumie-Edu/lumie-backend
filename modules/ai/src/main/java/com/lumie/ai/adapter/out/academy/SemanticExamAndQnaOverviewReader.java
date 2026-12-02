package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ExamAndQnaOverview;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamQnaOverviewEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamOverviewOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.content.api.ContentAssistantService;
import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.api.ExamAssistantService.ExamPurpose;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticExamAndQnaOverviewReader implements SemanticDomainReader {
    private static final String POPULATION = "exam_qna_overview";
    private final ExamAssistantService exams;
    private final ContentAssistantService content;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof ExamAndQnaOverview;
    }

    @Override
    public Class<ExamQnaOverviewEvidence> valueType(SemanticQuery query) {
        return ExamQnaOverviewEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof ExamAndQnaOverview impact) || impact.examName() == null) {
            throw new AiException(AiErrorCode.INVALID_TOOL);
        }
        return authorizeCanonical(query, POPULATION, List.of(), scope)
                ? Material.ready(POPULATION, List.of()) : Material.limited(null);
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population,
            List<CanonicalReference> references, AccessScope scope) {
        return supports(query) && POPULATION.equals(population) && references.isEmpty() && scope.complete()
                && ("OWNER".equals(scope.role()) || "MANAGER".equals(scope.role()));
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope) || accounts.getActiveUserRole(scope.actorId()).filter(scope.role()::equals).isEmpty()) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var query = (ExamAndQnaOverview) plan.query();
        if (query.examName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var now = Instant.now();
        var matches = exams.findPurposeExams(query.examName(), ExamPurpose.EXAM_MANAGEMENT);
        long unansweredCount = content.unansweredCount(now);
        ExamQnaOverviewEvidence value;
        if (matches.size() != 1) {
            value = new ExamQnaOverviewEvidence(matches.isEmpty() ? ExamOverviewOutcome.NOT_FOUND
                    : ExamOverviewOutcome.AMBIGUOUS, query.examName(), 0, null, unansweredCount);
        } else {
            var exam = matches.getFirst();
            var average = exams.officialAverage(exam.id());
            value = new ExamQnaOverviewEvidence(average.resultCount() == 0
                    ? ExamOverviewOutcome.NO_RESULTS : ExamOverviewOutcome.AVAILABLE,
                    exam.name(), average.resultCount(), average.averageScore(), unansweredCount);
        }
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, now,
                value.examOutcome() != ExamOverviewOutcome.AMBIGUOUS);
    }

    @Override
    public String render(Result result) {
        var value = (ExamQnaOverviewEvidence) result.values();
        var average = switch (value.examOutcome()) {
            case NOT_FOUND -> "해당 이름의 공식 시험을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 시험이 여러 개라 평균을 확인할 시험을 지정해 주세요.";
            case NO_RESULTS -> value.examName() + "의 공식 응시 결과가 없어 평균을 산정할 수 없습니다.";
            case AVAILABLE -> value.examName() + " 공식 평균은 " + value.averageScore()
                    + "점입니다. (응시 결과 " + value.officialResultCount() + "건)";
        };
        return average + "\nQ&A 미답변 질문은 " + value.unansweredQnaCount() + "건입니다.";
    }
}
