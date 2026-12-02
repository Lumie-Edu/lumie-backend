package com.lumie.ai.adapter.in.scheduling;

import com.lumie.ai.application.service.AcademyAssistantRetentionService;
import com.lumie.tenant.api.TenantService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;

@Component
public class AcademyAssistantRetentionScheduler {
    private final RetentionSweepRunner runner;
    public AcademyAssistantRetentionScheduler(TenantService tenants,AcademyAssistantRetentionService retention,
            @Value("${lumie.ai.academy-assistant.retention-delay-ms:3600000}") long intervalMillis) {
        if (intervalMillis<1000 || intervalMillis>3600000) throw new IllegalArgumentException("Retention cadence must be between one second and one hour");
        this.runner=new RetentionSweepRunner(tenants,retention,System::nanoTime);
    }

    @Scheduled(fixedDelayString = "${lumie.ai.academy-assistant.retention-delay-ms:3600000}")
    @SchedulerLock(name = "academy-assistant-retention", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void deleteExpired() { runner.run(); }
}
