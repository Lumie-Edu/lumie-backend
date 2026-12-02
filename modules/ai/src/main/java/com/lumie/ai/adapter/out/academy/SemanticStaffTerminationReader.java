package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.StaffTerminationPreview;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffTerminationEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffTerminationOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffTerminationTarget;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.common.auth.Role;
import com.lumie.staff.api.StaffService;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class SemanticStaffTerminationReader implements SemanticDomainReader {
    private static final String POPULATION = "staff_termination_preview";
    private final AuthService accounts;
    private final StaffService staff;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof StaffTerminationPreview;
    }

    @Override
    public Class<StaffTerminationEvidence> valueType(SemanticQuery query) {
        return StaffTerminationEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof StaffTerminationPreview preview) || preview.staffName() == null) {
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
        var query = (StaffTerminationPreview) plan.query();
        if (query.staffName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = preview(query.staffName(), scope);
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() == StaffTerminationOutcome.READY);
    }

    private StaffTerminationEvidence preview(String name, AccessScope scope) {
        var matches = accounts.findAccountsByDisplayName(name, 2);
        if (matches.isEmpty()) return unavailable(StaffTerminationOutcome.NOT_FOUND);
        if (matches.size() != 1) return unavailable(StaffTerminationOutcome.AMBIGUOUS);
        var account = matches.getFirst();
        var candidate = staff.findTerminationCandidate(account.userId());
        if (candidate.isEmpty()) return unavailable(StaffTerminationOutcome.NOT_FOUND);
        var targetRole = accounts.getUserRoles(List.of(account.userId())).get(account.userId());
        if (account.userId() == scope.actorId() || targetRole == null
                || !Role.valueOf(scope.role()).canManage(Role.valueOf(targetRole))) {
            return unavailable(StaffTerminationOutcome.FORBIDDEN);
        }
        var profile = candidate.orElseThrow();
        if (!Boolean.TRUE.equals(profile.active())) return unavailable(StaffTerminationOutcome.INACTIVE);
        var target = new StaffTerminationTarget(profile.staffId(), account.userId(), profile.version());
        return new StaffTerminationEvidence(StaffTerminationOutcome.READY, account.name(), target);
    }

    private static StaffTerminationEvidence unavailable(StaffTerminationOutcome outcome) {
        return new StaffTerminationEvidence(outcome, null, null);
    }

    @Override
    public String render(Result result) {
        var preview = (StaffTerminationEvidence) result.values();
        return switch (preview.outcome()) {
            case READY -> preview.staffName() + " 직원의 퇴사 처리 요청입니다. 승인하면 직원이 비활성화됩니다.";
            case NOT_FOUND -> "해당 이름의 직원을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 계정이 여러 개라 퇴사 처리할 직원을 확정할 수 없습니다.";
            case INACTIVE -> "해당 직원은 이미 비활성 상태입니다.";
            case FORBIDDEN -> "현재 권한으로 해당 직원의 퇴사 처리를 승인할 수 없습니다.";
        };
    }
}
