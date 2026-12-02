package com.lumie.tenant.adapter.out.persistence;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.adapter.in.internal.TenantServiceAdapter;
import com.lumie.tenant.api.TenantService.BrandingField;
import com.lumie.tenant.api.TenantService.ChatbotBranding;
import com.lumie.tenant.api.TenantStatus;
import com.lumie.tenant.application.service.HostTenantResolver;
import com.lumie.tenant.application.service.TenantQueryService;
import com.lumie.tenant.application.service.TenantRegistrationService;
import com.lumie.tenant.domain.entity.Tenant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class TenantChatbotBoundaryTest {
    private final TenantJpaRepository repository = mock(TenantJpaRepository.class);
    private final TenantPersistenceAdapter persistence = new TenantPersistenceAdapter(repository);
    private final TenantServiceAdapter service = new TenantServiceAdapter(
            new TenantQueryService(persistence, mock(HostTenantResolver.class)),
            mock(TenantRegistrationService.class), persistence);

    @Test
    void forwardsTheAuthenticatedTenantIdentityAndReadsOnlyTheRequestedBranding() {
        var branding = mock(TenantJpaRepository.ChatbotBrandingRow.class);
        when(branding.getDisplayName()).thenReturn("표시 이름");
        when(branding.getHasLogo()).thenReturn(true);
        var displayName = mock(TenantJpaRepository.ChatbotDisplayNameRow.class);
        when(displayName.getDisplayName()).thenReturn("표시 이름");

        when(repository.findChatbotIdentity(6, "tenant-a", TenantStatus.ACTIVE)).thenReturn(Optional.of("학원"));
        when(repository.findChatbotBranding(6, "tenant-a", TenantStatus.ACTIVE)).thenReturn(Optional.of(branding));
        when(repository.findChatbotDisplayName(6, "tenant-a", TenantStatus.ACTIVE)).thenReturn(Optional.of(displayName));
        when(repository.findChatbotLogoPresence(6, "tenant-a", TenantStatus.ACTIVE)).thenReturn(Optional.of(true));

        TenantContextHolder.withinContext("tenant-a", 6L, () -> {
            assertThat(service.getCurrentChatbotIdentity()).contains("학원");
            assertThat(service.getCurrentChatbotBranding()).contains(new ChatbotBranding("표시 이름", true));
            assertThat(service.getCurrentChatbotBranding(BrandingField.DISPLAY_NAME))
                    .contains(new ChatbotBranding("표시 이름", false));
            assertThat(service.getCurrentChatbotBranding(BrandingField.LOGO)).contains(new ChatbotBranding(null, true));
        });
        TenantContextHolder.withinContext("tenant-b", 7L, () -> {
            assertThat(service.getCurrentChatbotIdentity()).isEmpty();
            assertThat(service.getCurrentChatbotBranding(BrandingField.LOGO)).isEmpty();
        });
    }

    @Test
    void maintenanceIncludesSuspendedTenantsAndExcludesDeletedTenants() {
        var active = Tenant.create("tenant-a", "A", "A");
        active.startProvisioning();
        active.activate();
        var suspended = Tenant.create("tenant-b", "B", "B");
        suspended.startProvisioning();
        suspended.activate();
        suspended.suspend();
        var deleted = Tenant.create("tenant-c", "C", "C");
        deleted.markAsDeleted();
        when(repository.findAll()).thenReturn(List.of(active, suspended, deleted));

        assertThat(service.listTenantsForMaintenance()).extracting(scope -> scope.slug())
                .containsExactly("tenant-a", "tenant-b");
        verify(repository).findAll();
        verifyNoMoreInteractions(repository);
    }
}
