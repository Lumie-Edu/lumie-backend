package com.lumie.tenant.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface TenantService {

    /** Minimal read scoped to the current authenticated tenant context. */
    Optional<String> getCurrentAssistantIdentity();

    /** Does not disclose storage keys or fetch the logo object. */
    Optional<AssistantBranding> getCurrentAssistantBranding();

    Optional<AssistantBranding> getCurrentAssistantBranding(BrandingField requested);
    enum BrandingField { DISPLAY_NAME, LOGO }

    record AssistantBranding(String displayName, boolean hasLogo) {}

    Optional<TenantData> getTenant(Long tenantId);

    Optional<TenantData> getTenantBySlug(String slug);

    /**
     * Slugs of all tenants in {@link TenantStatus#ACTIVE} state. Used by
     * cross-tenant background jobs (schedulers, sweepers) instead of querying
     * {@code information_schema.schemata} directly, so DELETED/SUSPENDED
     * tenants are skipped and the registry stays the single source of truth.
     */
    List<String> listActiveTenantSlugs();

    /**
     * All ACTIVE tenants with both id and slug populated. Preferred over
     * {@link #listActiveTenantSlugs()} for scheduler/sweeper loops post-
     * RLS — both fields are needed in the per-iteration
     * {@link com.lumie.common.tenant.TenantContextHolder} setup
     * (the RLS aspect reads the id, audit logging / MDC reads the slug).
     * Avoids the N+1 slug→id lookup that would otherwise need a
     * per-iteration {@link #getTenantBySlug(String)} call.
     */
    List<TenantData> listActiveTenants();

    /** Tenant identities for maintenance jobs that must expire data for suspended tenants too. */
    List<TenantScopeData> listTenantsForMaintenance();

    ValidateTenantResult validateTenant(String slug);

    CreateTenantResult createTenant(String instituteName);
    CreateTenantResult createTenant(String instituteName, List<String> subjects);

    void updatePlan(String tenantSlug, String planId);

    record TenantData(
            Long id,
            String slug,
            String name,
            TenantStatus status,
            Instant onboardingCompletedAt,
            String createdAt,
            String updatedAt
    ) {
        public boolean isActive() {
            return status == TenantStatus.ACTIVE;
        }
    }

    record TenantScopeData(Long id, String slug, TenantStatus status) {}

    record ValidateTenantResult(
            boolean valid,
            String message,
            Long tenantId
    ) {}

    record CreateTenantResult(
            boolean success,
            String message,
            Long tenantId,
            String tenantSlug
    ) {}
}
