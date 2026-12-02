package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassRemovalAnnouncementImpact;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassRemovalAnnouncementEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassRemovalOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.content.api.ContentAssistantService;
import com.lumie.common.tenant.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticClassRemovalAnnouncementImpactReader implements SemanticDomainReader {
    private static final String POPULATION = "class_removal_announcement_impact";
    private final ClassService classes;
    private final ContentAssistantService content;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof ClassRemovalAnnouncementImpact;
    }

    @Override
    public Class<ClassRemovalAnnouncementEvidence> valueType(SemanticQuery query) {
        return ClassRemovalAnnouncementEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof ClassRemovalAnnouncementImpact impact) || impact.className() == null) {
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
        var query = (ClassRemovalAnnouncementImpact) plan.query();
        if (query.className() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = impact(query.className());
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != ClassRemovalOutcome.AMBIGUOUS);
    }

    private ClassRemovalAnnouncementEvidence impact(String className) {
        var matches = classes.findExactAssistantClasses(
                TenantContextHolder.getRequiredTenant(), className, null);
        if (matches.totalCount() == 0) {
            return new ClassRemovalAnnouncementEvidence(ClassRemovalOutcome.NOT_FOUND, className, 0, 0);
        }
        if (matches.totalCount() != 1 || matches.classes().size() != 1) {
            return new ClassRemovalAnnouncementEvidence(ClassRemovalOutcome.AMBIGUOUS, className, 0, 0);
        }
        var classroom = matches.classes().getFirst();
        var impact = content.classRemovalAnnouncementImpact(classroom.id());
        return new ClassRemovalAnnouncementEvidence(ClassRemovalOutcome.FOUND, classroom.name(),
                impact.losingAllTargets(), impact.keepingOtherTargets());
    }

    @Override
    public String render(Result result) {
        var value = (ClassRemovalAnnouncementEvidence) result.values();
        return switch (value.outcome()) {
            case NOT_FOUND -> "해당 이름의 반을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 반이 여러 개라 어느 반인지 확인이 필요합니다.";
            case FOUND -> """
                    %s을 삭제해도 공지 본문은 남고, 해당 반과 공지의 대상 연결만 제거됩니다.
                    • 해당 반만 대상인 공지 %d건은 학생에게 숨겨지고 관리자 화면에는 남습니다.
                    • 다른 대상 반이 있는 공지 %d건은 남은 대상 반 학생이 계속 볼 수 있습니다.
                    • 학원 전체 공지의 공개 범위는 그대로입니다.""".formatted(
                    value.className(), value.losingAllTargets(), value.keepingOtherTargets());
        };
    }
}
