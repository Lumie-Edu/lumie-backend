package com.lumie.ai.adapter.in.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.lumie.ai.application.service.AcademyAssistantRetentionService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.api.TenantService;
import com.lumie.tenant.api.TenantStatus;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class AcademyAssistantRetentionBudgetTest {
    private static final long BUDGET=Duration.ofMinutes(8).toNanos();
    private final TenantService tenants=mock(TenantService.class);
    private final AcademyAssistantRetentionService retention=mock(AcademyAssistantRetentionService.class);
    @AfterEach void clear() { TenantContextHolder.clear();MDC.remove("tenantSlug");MDC.remove("tenantId"); }
    @Test void aBudgetAlreadyExhaustedBeforeTheFirstBatchPerformsNoRetentionWork() {
        when(tenants.listTenantsForMaintenance()).thenReturn(List.of(new TenantService.TenantScopeData(7L,"a",TenantStatus.ACTIVE)));
        var ticks=new AtomicInteger();
        new RetentionSweepRunner(tenants,retention,() -> ticks.getAndIncrement()==0?0:BUDGET).run();
        verifyNoInteractions(retention);assertThat(TenantContextHolder.getTenantId()).isNull();
        assertThat(MDC.get("tenantSlug")).isNull();assertThat(MDC.get("tenantId")).isNull();
    }
    @Test void budgetExhaustionAfterOneBatchDoesNotStartAnotherTenantOrRequeuedBatch() {
        when(tenants.listTenantsForMaintenance()).thenReturn(List.of(new TenantService.TenantScopeData(7L,"a",TenantStatus.ACTIVE),new TenantService.TenantScopeData(8L,"b",TenantStatus.ACTIVE)));
        var now=new AtomicLong();var batches=new AtomicInteger();
        when(retention.sweepBatch(any(),eq(100))).thenAnswer(call -> {
            assertThat(batches.incrementAndGet()).isEqualTo(1);
            assertThat(TenantContextHolder.getRequiredTenant()).isEqualTo("a");assertThat(TenantContextHolder.getTenantId()).isEqualTo(7L);
            now.set(BUDGET);return new AcademyAssistantRetentionService.SweepResult(0,0,0,true);
        });
        new RetentionSweepRunner(tenants,retention,now::get).run();
        verify(retention).sweepBatch(any(),eq(100));verifyNoMoreInteractions(retention);
        assertThat(TenantContextHolder.getTenantId()).isNull();assertThat(MDC.get("tenantSlug")).isNull();assertThat(MDC.get("tenantId")).isNull();
    }
    @Test void aFailedTenantCannotPreventTheNextTenantOrLeaveItsContextBehind() {
        when(tenants.listTenantsForMaintenance()).thenReturn(List.of(new TenantService.TenantScopeData(7L,"a",TenantStatus.ACTIVE),new TenantService.TenantScopeData(8L,"b",TenantStatus.ACTIVE)));
        var order=new java.util.ArrayList<String>();
        when(retention.sweepBatch(any(),eq(100))).thenAnswer(call -> {
            String slug=TenantContextHolder.getRequiredTenant();order.add(slug);
            assertThat(MDC.get("tenantSlug")).isEqualTo(slug);
            if (slug.equals("a")) throw new IllegalStateException("synthetic-private-document");
            assertThat(TenantContextHolder.getTenantId()).isEqualTo(8L);
            return new AcademyAssistantRetentionService.SweepResult(0,0,0,false);
        });
        new RetentionSweepRunner(tenants,retention,() -> 0).run();
        assertThat(order).containsExactly("a","b");verify(retention,times(2)).sweepBatch(any(),eq(100));
        assertThat(TenantContextHolder.getTenantId()).isNull();assertThat(MDC.get("tenantSlug")).isNull();assertThat(MDC.get("tenantId")).isNull();
    }
}
