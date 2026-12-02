package com.lumie.ai.adapter.in.scheduling;

import com.lumie.ai.application.service.AcademyAssistantRetentionService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.api.TenantService;
import java.time.Instant;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;

/** Bounded tenant sweep orchestration; the scheduling adapter owns its distributed lock. */
@Slf4j
final class RetentionSweepRunner {
    private final TenantService tenants;
    private final AcademyAssistantRetentionService retention;
    private final LongSupplier nanoTime;
    RetentionSweepRunner(TenantService tenants,AcademyAssistantRetentionService retention,LongSupplier nanoTime) {
        this.tenants=tenants;this.retention=retention;this.nanoTime=java.util.Objects.requireNonNull(nanoTime);
    }
    void run() {
        var remaining=new java.util.ArrayDeque<>(tenants.listTenantsForMaintenance());
        long stopAt=nanoTime.getAsLong()+java.time.Duration.ofMinutes(8).toNanos();
        while (!remaining.isEmpty() && nanoTime.getAsLong()<stopAt) {
            var tenant=remaining.removeFirst();
            try {
                boolean more=TenantContextHolder.withinContext(tenant.slug(), tenant.id(), () -> {
                    MDC.put("tenantSlug", tenant.slug());
                    MDC.put("tenantId", String.valueOf(tenant.id()));
                    try {
                        var batch=retention.sweepBatch(Instant.now(),100);
                        if (batch.deleted()+batch.compacted()+batch.discarded()>0) {
                            log.info("Academy assistant retention deleted={} compacted={} discarded={}",batch.deleted(),batch.compacted(),batch.discarded());
                        }
                        return batch.more();
                    } finally {
                        MDC.remove("tenantSlug");
                        MDC.remove("tenantId");
                    }
                });
                if (more) remaining.addLast(tenant);
            } catch (RuntimeException exception) {
                // Database/parser exception details can contain document values; emit fixed diagnostics.
                log.error("Academy assistant retention failed tenantId={} code=RETENTION_FAILED",tenant.id());
            }
        }
        if (!remaining.isEmpty()) log.info("Academy assistant retention budget reached remainingTenants={}",remaining.size());
    }
}
