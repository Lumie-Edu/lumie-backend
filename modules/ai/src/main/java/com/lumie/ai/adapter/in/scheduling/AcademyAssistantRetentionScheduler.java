package com.lumie.ai.adapter.in.scheduling;

import com.lumie.ai.application.service.AcademyAssistantRetentionService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.api.TenantService;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

@Slf4j
@Component
@RequiredArgsConstructor
public class AcademyAssistantRetentionScheduler {

    private final TenantService tenants;
    private final AcademyAssistantRetentionService retention;

    @Scheduled(fixedDelayString = "${lumie.ai.academy-assistant.retention-delay-ms:3600000}")
    @SchedulerLock(name = "academy-assistant-retention", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void deleteExpired() {
        for (TenantService.TenantScopeData tenant : tenants.listTenantsForMaintenance()) {
            try {
                TenantContextHolder.withinContext(tenant.slug(), tenant.id(), () -> {
                    MDC.put("tenantSlug", tenant.slug());
                    MDC.put("tenantId", String.valueOf(tenant.id()));
                    try {
                        long count = retention.deleteExpired(Instant.now());
                        if (count > 0) {
                            log.info("Expired academy assistant conversations removed count={}", count);
                        }
                    } finally {
                        MDC.remove("tenantSlug");
                        MDC.remove("tenantId");
                    }
                });
            } catch (RuntimeException exception) {
                log.error("Academy assistant retention failed for tenant {}", tenant.slug(), exception);
            }
        }
    }
}
