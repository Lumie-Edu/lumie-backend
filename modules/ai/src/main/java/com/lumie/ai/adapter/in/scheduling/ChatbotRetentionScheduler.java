package com.lumie.ai.adapter.in.scheduling;

import com.lumie.ai.application.service.ChatbotRetentionService;
import com.lumie.tenant.api.TenantService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;

@Component
public class ChatbotRetentionScheduler {
    private final RetentionSweepRunner runner;
    public ChatbotRetentionScheduler(TenantService tenants,ChatbotRetentionService retention,
            @Value("${lumie.ai.chatbot.retention-delay-ms:3600000}") long intervalMillis) {
        if (intervalMillis<1000 || intervalMillis>3600000) throw new IllegalArgumentException("Retention cadence must be between one second and one hour");
        this.runner=new RetentionSweepRunner(tenants,retention,System::nanoTime);
    }

    @Scheduled(fixedDelayString = "${lumie.ai.chatbot.retention-delay-ms:3600000}")
    @SchedulerLock(name = "chatbot-retention", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void deleteExpired() { runner.run(); }
}
