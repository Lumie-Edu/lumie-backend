package com.lumie.tenant.application.port.out;

import com.lumie.tenant.domain.entity.Tenant;
import com.lumie.tenant.api.TenantService.ChatbotBranding;
import com.lumie.tenant.api.TenantService.BrandingField;
import com.lumie.tenant.api.TenantStatus;

import java.util.List;
import java.util.Optional;

public interface TenantPersistencePort {
    Optional<String> findChatbotIdentity(long tenantId, String slug);
    Optional<ChatbotBranding> findChatbotBranding(long tenantId, String slug);
    Optional<ChatbotBranding> findChatbotBranding(long tenantId, String slug, BrandingField requested);
    Tenant save(Tenant tenant);
    Optional<Tenant> findById(Long id);
    Optional<Tenant> findBySlug(String slug);
    boolean existsBySlug(String slug);
    List<Tenant> findAllByStatus(TenantStatus status);
    List<Tenant> findAll();
    void delete(Tenant tenant);
}
