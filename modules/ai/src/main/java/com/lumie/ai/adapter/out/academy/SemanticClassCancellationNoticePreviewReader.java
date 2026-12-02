package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassCancellationNoticePreview;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassCancellationNoticeEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassCancellationNoticeOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.ai.application.service.ClassCancellationNoticeTargets;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticClassCancellationNoticePreviewReader implements SemanticDomainReader {
    private static final String POPULATION = "class_cancellation_notice_preview";
    private final ClassCancellationNoticeTargets targets;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof ClassCancellationNoticePreview;
    }

    @Override
    public Class<ClassCancellationNoticeEvidence> valueType(SemanticQuery query) {
        return ClassCancellationNoticeEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof ClassCancellationNoticePreview impact) || impact.className() == null) {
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
        var query = (ClassCancellationNoticePreview) plan.query();
        if (query.className() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var now = Instant.now();
        var value = targets.resolve(query.className(), now);
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, now,
                value.outcome() == ClassCancellationNoticeOutcome.READY);
    }

    @Override
    public String render(Result result) {
        var value = (ClassCancellationNoticeEvidence) result.values();
        return switch (value.outcome()) {
            case NOT_FOUND -> "해당 이름의 반을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 반이 여러 개라 어느 반인지 확인이 필요합니다.";
            case READY -> value.className() + "에만 공개할 휴강 공지 미리보기입니다.\n제목: " + value.target().title()
                    + "\n본문: " + value.target().content();
        };
    }
}
