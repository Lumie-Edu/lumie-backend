package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.StaffActivation;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffActivationEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffActivationOutcome;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.staff.api.StaffService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticStaffActivationReader implements SemanticDomainReader {
    private static final String POPULATION = "named_staff_activation";
    private static final int MAX_ACCOUNTS = 20;
    private final AuthService accounts;
    private final StaffService staff;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof StaffActivation;
    }

    @Override
    public Class<StaffActivationEvidence> valueType(SemanticQuery query) {
        return StaffActivationEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof StaffActivation activation) || activation.staffName() == null) {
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
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope) || accounts.getActiveUserRole(scope.actorId()).filter(scope.role()::equals).isEmpty()) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var query = (StaffActivation) plan.query();
        if (query.staffName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);

        var outcome = activation(query.staffName());
        return new Result(query.metric(), query, POPULATION, List.of(), new StaffActivationEvidence(outcome),
                scope, Instant.now(), outcome != StaffActivationOutcome.AMBIGUOUS);
    }

    private StaffActivationOutcome activation(String name) {
        var accountIds = accounts.findAccountIdsByDisplayName(name, MAX_ACCOUNTS + 1);
        if (accountIds.isEmpty()) return StaffActivationOutcome.NOT_FOUND;
        if (accountIds.size() > MAX_ACCOUNTS) return StaffActivationOutcome.AMBIGUOUS;
        var activationFlags = staff.findStaffActivationByAccountIds(accountIds);
        return switch (activationFlags.size()) {
            case 0 -> StaffActivationOutcome.NOT_FOUND;
            case 1 -> activationFlags.getFirst() ? StaffActivationOutcome.ACTIVE : StaffActivationOutcome.INACTIVE;
            default -> StaffActivationOutcome.AMBIGUOUS;
        };
    }

    @Override
    public String render(Result result) {
        var value = (StaffActivationEvidence) result.values();
        return switch (value.outcome()) {
            case ACTIVE -> "해당 직원은 활성 상태입니다.";
            case INACTIVE -> "해당 직원은 비활성 상태입니다.";
            case NOT_FOUND -> "해당 이름의 직원을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 직원이 여러 명이라 활성 여부를 확인할 수 없습니다.";
        };
    }
}
