package com.lumie.tenant.adapter.out.persistence;

import com.lumie.tenant.application.port.out.TenantPersistencePort;
import com.lumie.tenant.domain.entity.Tenant;
import com.lumie.tenant.api.TenantService.AssistantBranding;
import com.lumie.tenant.api.TenantService.BrandingField;
import com.lumie.tenant.api.TenantStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class TenantPersistenceAdapter implements TenantPersistencePort {

    private final TenantJpaRepository tenantJpaRepository;

    @Override
    public Optional<String> findAssistantIdentity(long tenantId, String slug) {
        return tenantJpaRepository.findAssistantIdentity(tenantId, slug, TenantStatus.ACTIVE);
    }

    @Override
    public Optional<AssistantBranding> findAssistantBranding(long tenantId, String slug) {
        return tenantJpaRepository.findAssistantBranding(tenantId, slug, TenantStatus.ACTIVE)
                .map(row -> new AssistantBranding(row.getDisplayName(), row.getHasLogo()));
    }

    @Override
    public Optional<AssistantBranding> findAssistantBranding(long tenantId, String slug, BrandingField requested) {
        return switch (requested) {
            case DISPLAY_NAME -> tenantJpaRepository.findAssistantDisplayName(tenantId, slug, TenantStatus.ACTIVE)
                    .map(row -> new AssistantBranding(row.getDisplayName(), false));
            case LOGO -> tenantJpaRepository.findAssistantLogoPresence(tenantId, slug, TenantStatus.ACTIVE)
                    .map(hasLogo -> new AssistantBranding(null, hasLogo));
        };
    }

    @Override
    public Tenant save(Tenant tenant) {
        return tenantJpaRepository.save(tenant);
    }

    @Override
    public Optional<Tenant> findById(Long id) {
        return tenantJpaRepository.findById(id);
    }

    @Override
    public Optional<Tenant> findBySlug(String slug) {
        return tenantJpaRepository.findBySlug(slug);
    }

    @Override
    public boolean existsBySlug(String slug) {
        return tenantJpaRepository.existsBySlug(slug);
    }

    @Override
    public List<Tenant> findAllByStatus(TenantStatus status) {
        return tenantJpaRepository.findAllByStatus(status);
    }

    @Override
    public List<Tenant> findAll() {
        return tenantJpaRepository.findAll();
    }

    @Override
    public void delete(Tenant tenant) {
        tenantJpaRepository.delete(tenant);
    }
}
