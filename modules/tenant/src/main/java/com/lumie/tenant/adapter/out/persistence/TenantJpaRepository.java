package com.lumie.tenant.adapter.out.persistence;

import com.lumie.tenant.domain.entity.Tenant;
import com.lumie.tenant.api.TenantStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TenantJpaRepository extends JpaRepository<Tenant, Long> {

    @Query("""
            SELECT t.name FROM Tenant t
            WHERE t.id = :tenantId AND t.slug.value = :slug AND t.status = :status
            """)
    Optional<String> findAssistantIdentity(@Param("tenantId") long tenantId, @Param("slug") String slug,
                                           @Param("status") TenantStatus status);

    @Query("""
            SELECT t.displayName AS displayName,
                   CASE WHEN t.logoObjectKey IS NULL OR TRIM(t.logoObjectKey) = '' THEN false ELSE true END AS hasLogo
            FROM Tenant t
            WHERE t.id = :tenantId AND t.slug.value = :slug AND t.status = :status
            """)
    Optional<AssistantBrandingRow> findAssistantBranding(@Param("tenantId") long tenantId,
            @Param("slug") String slug, @Param("status") TenantStatus status);

    @Query("""
            SELECT t.id AS tenantId, t.displayName AS displayName FROM Tenant t
            WHERE t.id = :tenantId AND t.slug.value = :slug AND t.status = :status
            """)
    Optional<AssistantDisplayNameRow> findAssistantDisplayName(@Param("tenantId") long tenantId,
            @Param("slug") String slug, @Param("status") TenantStatus status);

    @Query("""
            SELECT CASE WHEN t.logoObjectKey IS NULL OR TRIM(t.logoObjectKey) = '' THEN false ELSE true END
            FROM Tenant t WHERE t.id = :tenantId AND t.slug.value = :slug AND t.status = :status
            """)
    Optional<Boolean> findAssistantLogoPresence(@Param("tenantId") long tenantId,
            @Param("slug") String slug, @Param("status") TenantStatus status);

    interface AssistantDisplayNameRow {
        Long getTenantId();
        String getDisplayName();
    }

    interface AssistantBrandingRow {
        String getDisplayName();
        boolean getHasLogo();
    }

    @Query("SELECT t FROM Tenant t WHERE t.slug.value = :slug")
    Optional<Tenant> findBySlug(@Param("slug") String slug);

    @Query("SELECT COUNT(t) > 0 FROM Tenant t WHERE t.slug.value = :slug")
    boolean existsBySlug(@Param("slug") String slug);

    List<Tenant> findAllByStatus(TenantStatus status);
}
