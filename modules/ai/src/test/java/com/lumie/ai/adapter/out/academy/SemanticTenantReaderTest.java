package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Identified;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.api.TenantService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class SemanticTenantReaderTest {
    private final TenantService tenants = mock(TenantService.class);
    private final SemanticTenantReader reader = new SemanticTenantReader(tenants);
    private final AccessScope instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(), List.of(), true);

    @Test
    void currentIdentityUsesOnlyItsOwnProjection() {
        when(tenants.getCurrentAssistantIdentity()).thenReturn(Optional.of("솔빛 운영 법인"));

        TenantContextHolder.withinContext("test-academy", 7L, () -> {
            var result = reader.read(plan(new SemanticQuery.CurrentTenantIdentity()), instructor);
            assertThat(result.values()).isEqualTo(new Identified("솔빛 운영 법인", "tenant_identity", List.of()));
            assertThat(reader.render(result)).contains("솔빛 운영 법인");
        });
    }

    @Test
    void rendersCurrentBrandingWithCanonicalPublicLogoPath() {
        when(tenants.getCurrentAssistantBranding())
                .thenReturn(Optional.of(new TenantService.AssistantBranding("솔빛학원", true)));

        TenantContextHolder.withinContext("test-academy", 7L, () -> {
            var result = reader.read(plan(new SemanticQuery.CurrentTenantBranding()), instructor);
            assertThat(reader.render(result)).contains("솔빛학원", "/api/v1/tenants/test-academy/logo");
        });
    }

    @Test
    void requestedBrandingProjectionReadsAndRendersOnlyThatField() {
        when(tenants.getCurrentAssistantBranding(TenantService.BrandingField.LOGO))
                .thenReturn(Optional.of(new TenantService.AssistantBranding(null, true)));

        TenantContextHolder.withinContext("test-academy", 7L, () -> {
            var query=new SemanticQuery.CurrentTenantBranding(SemanticQuery.BrandingProjection.LOGO);
            var result=reader.read(plan(query),instructor);
            assertThat(result.values()).isEqualTo(new Identified(null,"tenant_branding",
                    List.of("/api/v1/tenants/test-academy/logo")));
            assertThat(reader.render(result)).doesNotContain("표시 이름");
        });
        verify(tenants).getCurrentAssistantBranding(TenantService.BrandingField.LOGO);
        verifyNoMoreInteractions(tenants);
    }

    @Test
    void missingDisplayNameAndLogoRemainAbsent() {
        when(tenants.getCurrentAssistantBranding())
                .thenReturn(Optional.of(new TenantService.AssistantBranding(null, false)));

        TenantContextHolder.withinContext("test-academy", 7L, () -> {
            var result = reader.read(plan(new SemanticQuery.CurrentTenantBranding()), instructor);
            assertThat(reader.render(result)).contains("표시 이름이 등록되어 있지 않습니다", "로고가 등록되어 있지 않습니다")
                    .doesNotContain("/api/v1/tenants/");
        });
    }

    @Test
    void roleGuardUsesAuthenticatedRoleWithoutTenantReadOrWrite() {
        TenantContextHolder.withinContext("test-academy", 7L, () -> {
            var result = reader.read(plan(new SemanticQuery.TenantRenameGuard()), instructor);
            assertThat(reader.render(result)).contains("원장 권한", "변경하지 않았습니다");
        });
        verifyNoInteractions(tenants);
    }

    @Test
    void rejectsMismatchedContextAndAnyNonemptyCanonicalReference() {
        var query = new SemanticQuery.CurrentTenantIdentity();
        TenantContextHolder.withinContext("test-academy", 8L, () ->
                assertThatThrownBy(() -> reader.read(plan(query), instructor)).isInstanceOf(AiException.class));
        TenantContextHolder.withinContext("test-academy", 7L, () ->
                assertThat(reader.authorizeCanonical(query, "tenant_identity",
                        List.of(new CanonicalReference(Kind.CLASS, 3L)), instructor)).isFalse());
        verifyNoInteractions(tenants);
    }

    private ResolvedPlan plan(SemanticQuery query) {
        var material = reader.prepare(query, 0, instructor, null);
        return new ResolvedPlan(UUID.randomUUID(), 0, query, material.resources(), material.population(), instructor.stamp());
    }
}
