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
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.api.TenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Component
@RequiredArgsConstructor
public class SemanticTenantReader implements SemanticDomainReader {
    private final TenantService tenants;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof SemanticQuery.CurrentTenantIdentity
                || query instanceof SemanticQuery.CurrentTenantBranding
                || query instanceof SemanticQuery.TenantRenameGuard
                || query instanceof SemanticQuery.TenantDeletionGuard;
    }


    @Override
    public Class<? extends Values> valueType(SemanticQuery query) {
        return Identified.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        return Material.ready(population(query), List.of());
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> references,
                                      AccessScope scope) {
        return supports(query) && population(query).equals(population) && references.isEmpty()
                && Objects.equals(TenantContextHolder.getTenantId(), scope.tenantId())
                && List.of("OWNER", "MANAGER", "INSTRUCTOR").contains(scope.role());
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope)) {
            throw denied();
        }
        var query = plan.query();
        String population = plan.population();
        Identified values = switch (query) {
            case SemanticQuery.CurrentTenantIdentity ignored -> new Identified(
                    tenants.getCurrentAssistantIdentity().orElseThrow(SemanticTenantReader::denied),
                    population, List.of());
            case SemanticQuery.CurrentTenantBranding requested -> {
                var projection=requested.projection();
                var branding = (projection==null ? tenants.getCurrentAssistantBranding()
                        :tenants.getCurrentAssistantBranding(TenantService.BrandingField.valueOf(projection.name())))
                        .orElseThrow(SemanticTenantReader::denied);
                var logo = branding.hasLogo()
                        ? List.of("/api/v1/tenants/" + TenantContextHolder.getRequiredTenant() + "/logo")
                        : List.<String>of();
                yield new Identified(branding.displayName(), population, logo);
            }
            case SemanticQuery.TenantDeletionGuard ignored -> new Identified("학원 삭제", population, List.of());
            case SemanticQuery.TenantRenameGuard ignored -> new Identified("학원 이름 변경", population, List.of());
            default -> throw new AiException(AiErrorCode.INVALID_TOOL);
        };
        return new Result(query.metric(), query, population, plan.resources(), values, scope, Instant.now(), scope.complete());
    }

    @Override
    public String render(Result result) {
        if (!(result.values() instanceof Identified value)
                || !population(result.query()).equals(value.category())) {
            throw new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
        }
        return switch (result.query()) {
            case SemanticQuery.CurrentTenantIdentity ignored -> "현재 " + value.name() + "의 데이터를 조회하고 있습니다.";
            case SemanticQuery.CurrentTenantBranding requested -> renderBranding(value,requested.projection());
            case SemanticQuery.TenantDeletionGuard ignored -> "현재 학원 삭제에는 원장 권한이 필요합니다. "
                    + "기존 학원 삭제 처리는 학원 상태를 삭제로 표시합니다. 학원 데이터와 사용자 계정의 "
                    + "일괄 영구 삭제는 이 절차에 포함되지 않습니다. 이 대화에서 학원이나 계정을 변경하지 않았습니다.";
            case SemanticQuery.TenantRenameGuard ignored -> "OWNER".equals(result.authorization().role())
                    ? "학원 이름은 학원 설정에서 변경할 수 있습니다. 이 대화에서는 변경하지 않았습니다."
                    : "학원 이름을 바꾸려면 원장 권한이 필요합니다. 변경하지 않았습니다.";
            default -> throw new AiException(AiErrorCode.INVALID_TOOL);
        };
    }

    private static String renderBranding(Identified value,SemanticQuery.BrandingProjection projection) {
        String display = value.name() == null || value.name().isBlank()
                ? "표시 이름이 등록되어 있지 않습니다."
                : "학원 표시 이름은 " + value.name() + "입니다.";
        String logo = value.details().isEmpty() ? "로고가 등록되어 있지 않습니다."
                : "등록된 로고: " + value.details().getFirst();
        if (projection==SemanticQuery.BrandingProjection.DISPLAY_NAME) return display;
        if (projection==SemanticQuery.BrandingProjection.LOGO) return logo;
        return display + "\n" + logo;
    }

    private static String population(SemanticQuery query) {
        return switch (query) {
            case SemanticQuery.CurrentTenantIdentity ignored -> "tenant_identity";
            case SemanticQuery.CurrentTenantBranding ignored -> "tenant_branding";
            case SemanticQuery.TenantRenameGuard ignored -> "tenant_rename_guard";
            case SemanticQuery.TenantDeletionGuard ignored -> "tenant_deletion_guard";
            default -> throw new AiException(AiErrorCode.INVALID_TOOL);
        };
    }

    private static AiException denied() {
        return new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
    }
}
