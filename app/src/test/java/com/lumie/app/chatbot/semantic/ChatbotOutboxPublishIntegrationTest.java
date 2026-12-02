package com.lumie.app.chatbot.semantic;

import com.lumie.ai.adapter.in.scheduling.ChatbotOutboxPublisher;
import com.lumie.ai.application.service.ChatbotOutboxService;
import com.lumie.app.AppDependencyContainers;
import com.lumie.tenant.api.TenantService;
import com.lumie.tenant.api.TenantStatus;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

@Tag("integration")
class ChatbotOutboxPublishIntegrationTest {

    @Test
    void returnedMessageStaysPendingAndPublishesOnceTheQueueExists() {
        try (var rabbit = AppDependencyContainers.rabbitMq()) {
            rabbit.start();
            var connections = new CachingConnectionFactory(rabbit.getHost(), rabbit.getMappedPort(5672));
            connections.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
            connections.setPublisherReturns(true);
            try {
                var rabbitTemplate = new RabbitTemplate(connections);
                rabbitTemplate.setMandatory(true);
                var queue = new Queue("chatbot-test." + UUID.randomUUID(), false);
                var outbox = mock(ChatbotOutboxService.class);
                var tenants = mock(TenantService.class);
                when(tenants.listActiveTenants()).thenReturn(List.of(
                        new TenantService.TenantData(7L, "test", "Test", TenantStatus.ACTIVE, null, null, null)));
                when(outbox.pending()).thenReturn(List.of(new ChatbotOutboxService.OutboxEvent(1L, "event-id", "{}")));
                var publisher = new ChatbotOutboxPublisher(outbox, tenants, rabbitTemplate);
                ReflectionTestUtils.setField(publisher, "queueName", queue.getName());

                publisher.publishPending();
                verify(outbox, never()).markPublished(1L);

                new RabbitAdmin(connections).declareQueue(queue);
                publisher.publishPending();
                verify(outbox).markPublished(1L);
                assertThat(rabbitTemplate.receive(queue.getName(), 3_000)).isNotNull();
            } finally {
                connections.destroy();
            }
        }
    }
}
