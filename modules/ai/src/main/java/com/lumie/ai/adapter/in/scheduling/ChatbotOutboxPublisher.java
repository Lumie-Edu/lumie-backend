package com.lumie.ai.adapter.in.scheduling;

import com.lumie.ai.application.service.ChatbotOutboxService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.tenant.api.TenantService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatbotOutboxPublisher {

    private static final long CYCLE_BUDGET_NANOS = Duration.ofSeconds(20).toNanos();
    private static final long CONFIRM_BUDGET_NANOS = Duration.ofSeconds(3).toNanos();

    private final ChatbotOutboxService outbox;
    private final TenantService tenants;
    private final RabbitTemplate rabbitTemplate;
    @Value("${lumie.ai.chatbot.queue:chatbot.turn-request}")
    private String queueName;
    private long lastTenantId;

    @Scheduled(fixedDelayString = "${lumie.ai.chatbot.outbox-delay-ms:500}")
    @SchedulerLock(name = "chatbot-outbox", lockAtMostFor = "PT30S", lockAtLeastFor = "PT1S")
    public void publishPending() {
        long deadline = System.nanoTime() + CYCLE_BUDGET_NANOS;
        long cursor = lastTenantId;
        var ordered = tenants.listActiveTenants().stream()
                .sorted(Comparator.comparing((TenantService.TenantData tenant) -> tenant.id() <= cursor)
                        .thenComparing(TenantService.TenantData::id))
                .toList();
        for (var tenant : ordered) {
            if (deadline - System.nanoTime() <= 0 || Thread.currentThread().isInterrupted()) break;
            lastTenantId = tenant.id();
            try {
                TenantContextHolder.withinContext(tenant.slug(), tenant.id(), () -> {
                    MDC.put("tenantSlug", tenant.slug());
                    MDC.put("tenantId", String.valueOf(tenant.id()));
                    try {
                        outbox.recoverExpiredLeases(java.time.Instant.now());
                        publishTenantBatch(deadline);
                    } finally {
                        MDC.remove("tenantSlug");
                        MDC.remove("tenantId");
                    }
                });
            } catch (RuntimeException exception) {
                log.error("Chatbot outbox batch failed tenantId={} code=OUTBOX_BATCH_FAILED",tenant.id());
            }
        }
    }

    private void publishTenantBatch(long deadline) {
        var batch = new ArrayList<PendingPublish>();
        for (var event : outbox.pending()) {
            if (deadline - System.nanoTime() <= 0) break;
            var correlation = new CorrelationData();
            try {
                byte[] body = event.payload().getBytes(StandardCharsets.UTF_8);
                rabbitTemplate.send("", queueName, persistent(body, event.eventId()), correlation);
                batch.add(new PendingPublish(event, correlation));
            } catch (RuntimeException failure) {
                log.warn("Chatbot outbox publish failed eventId={} code=OUTBOX_SEND_FAILED", event.eventId());
                break;
            }
        }

        long confirmDeadline = Math.min(deadline, System.nanoTime() + CONFIRM_BUDGET_NANOS);
        for (var pending : batch) {
            if (deadline - System.nanoTime() <= 0) break;
            var event = pending.event();
            try {
                var correlation = pending.correlation();
                var confirm = correlation.getFuture()
                        .get(Math.max(0, confirmDeadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (confirm.isAck() && correlation.getReturned() == null) {
                    outbox.markPublished(event.id());
                } else {
                    log.warn("Chatbot outbox publish failed eventId={} code={}", event.eventId(),
                            correlation.getReturned() == null ? "OUTBOX_NACK" : "OUTBOX_UNROUTABLE");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (TimeoutException timeout) {
                log.warn("Chatbot outbox publish failed eventId={} code=OUTBOX_CONFIRM_TIMEOUT", event.eventId());
            } catch (ExecutionException | RuntimeException failure) {
                log.warn("Chatbot outbox publish failed eventId={} code=OUTBOX_PUBLISH_FAILED", event.eventId());
            }
        }
    }

    private record PendingPublish(ChatbotOutboxService.OutboxEvent event, CorrelationData correlation) {}

    private Message persistent(byte[] body, String eventId) {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setMessageId(eventId);
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        return new Message(body, properties);
    }
}
