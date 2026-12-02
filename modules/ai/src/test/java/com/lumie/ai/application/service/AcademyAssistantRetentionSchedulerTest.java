package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.lumie.ai.adapter.in.scheduling.AcademyAssistantRetentionScheduler;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.api.TenantService;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AcademyAssistantRetentionSchedulerTest {
    @Test void multipleBatchesRotateTenantsInsteadOfStarvingLaterTenants() {
        var tenants=mock(TenantService.class);var retention=mock(AcademyAssistantRetentionService.class);
        when(tenants.listTenantsForMaintenance()).thenReturn(List.of(
                new TenantService.TenantScopeData(7L,"a",com.lumie.tenant.api.TenantStatus.ACTIVE),new TenantService.TenantScopeData(8L,"b",com.lumie.tenant.api.TenantStatus.ACTIVE)));
        var order=new ArrayList<String>();
        when(retention.sweepBatch(any(),eq(100))).thenAnswer(call -> {
            String tenant=TenantContextHolder.getRequiredTenant();order.add(tenant);
            return new AcademyAssistantRetentionService.SweepResult(0,1,0,order.size()==1);
        });
        new AcademyAssistantRetentionScheduler(tenants,retention,3600000).deleteExpired();
        assertThat(order).containsExactly("a","b","a");
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }
    @Test void cleanupCadenceCannotBeConfiguredBeyondAnHour() {
        var tenants=mock(TenantService.class);var retention=mock(AcademyAssistantRetentionService.class);
        assertThatThrownBy(() -> new AcademyAssistantRetentionScheduler(tenants,retention,3600001)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AcademyAssistantRetentionScheduler(tenants,retention,0)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(tenants,retention);
    }
}
