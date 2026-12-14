package com.lumie.exam.application.service;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.api.TenantService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.time.Instant;

@Component
@RequiredArgsConstructor
@Slf4j
public class OmrTemplateTimeoutSweeper {
    private final TenantService tenants;
    private final OmrTemplateTimeoutService timeoutService;

    @Scheduled(fixedDelay = 600_000)
    @SchedulerLock(name = "omrTemplateTimeoutSweeper", lockAtMostFor = "PT5M", lockAtLeastFor = "PT1M")
    public void sweep() {
        Instant cutoff = Instant.now().minus(Duration.ofHours(2));
        for (var tenant : tenants.listActiveTenants()) {
            try {
                TenantContextHolder.withinContext(tenant.slug(), tenant.id(), () -> timeoutService.failStale(cutoff));
            } catch (Exception e) {
                log.error("Failed to sweep stale OMR template jobs for tenant {}", tenant.slug(), e);
            }
        }
    }
}
