package com.lumie.ai.adapter.in.scheduling;

import com.lumie.ai.application.service.AcademyAssistantOutboxService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.api.TenantService;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

@Slf4j
@Component
@RequiredArgsConstructor
public class AcademyAssistantOutboxPublisher {

    private final AcademyAssistantOutboxService outbox;
    private final TenantService tenants;
    private final RabbitTemplate rabbitTemplate;
    @Value("${lumie.ai.academy-assistant.queue:academy-assistant.turn-request}")
    private String queueName;

    @Scheduled(fixedDelayString = "${lumie.ai.academy-assistant.outbox-delay-ms:500}")
    @SchedulerLock(name = "academy-assistant-outbox", lockAtMostFor = "PT30S", lockAtLeastFor = "PT1S")
    public void publishPending() {
        for (TenantService.TenantData tenant : tenants.listActiveTenants()) {
            try {
                TenantContextHolder.withinContext(tenant.slug(), tenant.id(), () -> {
                    MDC.put("tenantSlug", tenant.slug());
                    MDC.put("tenantId", String.valueOf(tenant.id()));
                    try {
                        outbox.recoverExpiredLeases(java.time.Instant.now());
                        publishTenantBatch();
                    } finally {
                        MDC.remove("tenantSlug");
                        MDC.remove("tenantId");
                    }
                });
            } catch (RuntimeException exception) {
                log.error("Academy assistant outbox batch failed tenantId={} code=OUTBOX_BATCH_FAILED",tenant.id());
            }
        }
    }

    private void publishTenantBatch() {
        for (AcademyAssistantOutboxService.OutboxEvent event : outbox.pending()) {
            try {
                byte[] body = event.payload().getBytes(StandardCharsets.UTF_8);
                Message message = persistent(body, event.eventId());
                rabbitTemplate.invoke(operations -> {
                    operations.send("", queueName, message);
                    operations.waitForConfirmsOrDie(3_000);
                    return null;
                });
                outbox.markPublished(event.id());
            } catch (Exception exception) {
                log.warn("Academy assistant outbox publish failed eventId={} code=OUTBOX_PUBLISH_FAILED",event.eventId());
            }
        }
    }

    private Message persistent(byte[] body, String eventId) {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setMessageId(eventId);
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        return new Message(body, properties);
    }
}
