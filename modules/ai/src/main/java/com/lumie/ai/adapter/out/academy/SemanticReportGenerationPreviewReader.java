package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ReportGenerationPreview;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.ReportGenerationPreviewEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ReportPreviewOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.ai.application.service.AcademyAssistantReportTargets;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticReportGenerationPreviewReader implements SemanticDomainReader {
    private static final String POPULATION = "report_generation_preview";
    private final AcademyAssistantReportTargets targets;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof ReportGenerationPreview;
    }

    @Override
    public Class<ReportGenerationPreviewEvidence> valueType(SemanticQuery query) {
        return ReportGenerationPreviewEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof ReportGenerationPreview impact) || impact.examName() == null) {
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
        var query = (ReportGenerationPreview) plan.query();
        if (query.examName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = targets.resolve(query.examName()).evidence();
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() == ReportPreviewOutcome.READY);
    }

    @Override
    public String render(Result result) {
        var value = (ReportGenerationPreviewEvidence) result.values();
        return switch (value.outcome()) {
            case NOT_FOUND -> "해당 이름의 공식 시험을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 공식 시험이 여러 개라 어느 시험인지 확인이 필요합니다.";
            case NO_STUDENTS -> "학생과 연결된 공식 응시 결과가 없어 생성 대상이 없습니다.";
            case LIMIT_EXCEEDED -> "성적표 생성 대상이 한도를 넘었습니다. 시험 관리에서 대상을 나누어 선택해 주세요.";
            case READY -> "%s의 공식 응시 결과에 연결된 학생 %d명의 성적표를 생성할 준비가 됐습니다. "
                    .formatted(value.examName(), value.studentCount())
                    + "같은 대화에 10분 내에 ‘승인’이라고 답하면 생성 작업을 등록합니다.";
        };
    }
}
