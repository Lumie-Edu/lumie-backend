package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Identified;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.dto.response.SemanticExecution.Values;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SemanticCurrentAccountReader implements SemanticDomainReader {
    private static final String POPULATION = "authenticated_account";
    private final AuthService auth;

    @Override
    public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(SemanticQuery.CurrentAccountDetails.class);
    }

    @Override
    public Class<? extends Values> valueType(SemanticQuery query) {
        return Identified.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        return Material.ready(POPULATION, List.of());
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> references,
                                      AccessScope scope) {
        return supports(query) && POPULATION.equals(population) && references.isEmpty() && scope.complete()
                && Objects.equals(TenantContextHolder.getTenantId(), scope.tenantId())
                && scope.actorId() > 0 && List.of("OWNER", "MANAGER", "INSTRUCTOR").contains(scope.role());
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope) || !(plan.query() instanceof SemanticQuery.CurrentAccountDetails account)
                || account.projection() == null) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        // The Backend already resolved the active Auth role for this authenticated actor.
        String value = switch (account.projection()) {
            case ROLE -> scope.role();
            case DISPLAY_NAME -> auth.getUserDisplayName(scope.actorId()).orElse(null);
        };
        return new Result(account.metric(), account, POPULATION, plan.resources(),
                new Identified(value, POPULATION, List.of()), scope, Instant.now(), true);
    }

    @Override
    public String render(Result result) {
        if (!(result.query() instanceof SemanticQuery.CurrentAccountDetails account) || account.projection() == null
                || !(result.values() instanceof Identified value) || !POPULATION.equals(value.category())) {
            throw new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
        }
        return switch (account.projection()) {
            case ROLE -> "현재 로그인한 내 계정의 역할은 " + value.name() + "입니다.";
            case DISPLAY_NAME -> value.name() == null
                    ? "현재 로그인한 계정의 저장된 표시 이름을 확인할 수 없습니다."
                    : "현재 로그인한 내 계정의 표시 이름은 " + value.name() + "입니다.";
        };
    }
}
