package com.lumie.ai.adapter.in.scheduling;

import com.lumie.ai.application.service.AcademyAssistantScheduleService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.api.TenantService;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "lumie.ai.academy-assistant.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class AcademyAssistantScheduleDispatcher {
    private final TenantService tenants;
    private final AcademyAssistantScheduleService schedules;

    @Scheduled(fixedDelayString = "${lumie.ai.academy-assistant.schedule-delay-ms:30000}")
    @SchedulerLock(name = "academy-assistant-schedules", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
    public void deliverDueReminders() {
        Instant now = Instant.now();
        for (var tenant : tenants.listActiveTenants()) {
            try {
                TenantContextHolder.withinContext(tenant.slug(), tenant.id(), () -> {
                    for (var occurrence : schedules.due(now)) {
                        try {
                            schedules.dispatch(occurrence, now);
                        } catch (RuntimeException failure) {
                            // Avoid logging reminder instructions or text that may appear in a persistence exception.
                            log.error("Academy assistant schedule dispatch failed tenantId={} scheduleId={}",
                                    tenant.id(), occurrence.scheduleId());
                        }
                    }
                });
            } catch (RuntimeException failure) {
                log.error("Academy assistant schedule discovery failed tenantId={}", tenant.id());
            }
        }
    }
}
