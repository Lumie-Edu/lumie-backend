package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Count;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.dto.response.SemanticExecution.Values;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.staff.api.StaffService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class SemanticActiveStaffReader implements SemanticDomainReader {
    private static final String POPULATION = "active_staff";
    private final StaffService staff;

    @Override
    public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(SemanticQuery.ActiveStaffCount.class);
    }

    @Override
    public Class<? extends Values> valueType(SemanticQuery query) {
        return Count.class;
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!supports(query)) {
            throw new AiException(AiErrorCode.INVALID_TOOL);
        }
        return Material.ready(POPULATION, List.of());
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> references,
                                      AccessScope scope) {
        return supports(query) && POPULATION.equals(population) && references.isEmpty()
                && ("OWNER".equals(scope.role()) || "MANAGER".equals(scope.role()));
    }

    @Override
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope)) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        long count = staff.countActiveStaff(TenantContextHolder.getRequiredTenant());
        return new Result(plan.query().metric(), plan.query(), plan.population(), plan.resources(),
                new Count(count), scope, Instant.now(), true);
    }

    @Override
    public String render(Result result) {
        if (!supports(result.query()) || !(result.values() instanceof Count value)) {
            throw new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
        }
        return "활성 직원은 " + value.count() + "명입니다.";
    }
}
