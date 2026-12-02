package com.lumie.ai.adapter.in.scheduling;

import com.lumie.ai.application.service.ChatbotScheduleService;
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
@ConditionalOnProperty(name = "lumie.ai.chatbot.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class ChatbotScheduleDispatcher {
    private final TenantService tenants;
    private final ChatbotScheduleService schedules;

    @Scheduled(fixedDelayString = "${lumie.ai.chatbot.schedule-delay-ms:30000}")
    @SchedulerLock(name = "chatbot-schedules", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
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
                            log.error("Chatbot schedule dispatch failed tenantId={} scheduleId={}",
                                    tenant.id(), occurrence.scheduleId());
                        }
                    }
                });
            } catch (RuntimeException failure) {
                log.error("Chatbot schedule discovery failed tenantId={}", tenant.id());
            }
        }
    }
}
