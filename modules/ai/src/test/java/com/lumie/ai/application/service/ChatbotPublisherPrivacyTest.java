package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.lumie.ai.adapter.in.scheduling.ChatbotOutboxPublisher;
import com.lumie.tenant.api.TenantService;
import com.lumie.tenant.api.TenantStatus;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

class ChatbotPublisherPrivacyTest {
    private void assertRedacted(boolean publishFailure) {
        var outbox=mock(ChatbotOutboxService.class);var tenants=mock(TenantService.class);var rabbit=mock(RabbitTemplate.class);
        when(tenants.listActiveTenants()).thenReturn(List.of(new TenantService.TenantData(7L,"synthetic-a","fixture",TenantStatus.ACTIVE,null,null,null)));
        if (publishFailure) {
            when(outbox.pending()).thenReturn(List.of(new ChatbotOutboxService.OutboxEvent(1L,"event-1","{}")));
            doThrow(new IllegalStateException("fixture-private-score-and-authorization"))
                    .when(rabbit).send(anyString(), nullable(String.class), any(Message.class), any(CorrelationData.class));
        } else when(outbox.recoverExpiredLeases(any())).thenThrow(new IllegalStateException("fixture-private-score-and-authorization"));
        var logger=(Logger)LoggerFactory.getLogger(ChatbotOutboxPublisher.class);
        var appender=new ListAppender<ILoggingEvent>();appender.start();logger.addAppender(appender);
        try {
            new ChatbotOutboxPublisher(outbox,tenants,rabbit).publishPending();
            assertThat(appender.list).isNotEmpty();
            for (var event:appender.list) {
                assertThat(event.getFormattedMessage()).doesNotContain("fixture-private");
                assertThat(event.getThrowableProxy()).isNull();
            }
        } finally { logger.detachAppender(appender);appender.stop(); }
    }
    @Test
    void anAckForAReturnedMessageDoesNotMarkTheOutboxEventPublished() {
        var outbox = mock(ChatbotOutboxService.class);
        var tenants = mock(TenantService.class);
        var rabbit = mock(RabbitTemplate.class);
        when(tenants.listActiveTenants()).thenReturn(List.of(
                new TenantService.TenantData(7L, "synthetic-a", "fixture", TenantStatus.ACTIVE, null, null, null)));
        when(outbox.pending()).thenReturn(List.of(
                new ChatbotOutboxService.OutboxEvent(1L, "unroutable", "{}"),
                new ChatbotOutboxService.OutboxEvent(2L, "routed", "{}")));
        doAnswer(call -> {
            Message message = call.getArgument(2);
            CorrelationData correlation = call.getArgument(3);
            if ("unroutable".equals(message.getMessageProperties().getMessageId())) {
                correlation.setReturned(new ReturnedMessage(message, 312, "NO_ROUTE", "", "chatbot.turn-request"));
            }
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).send(eq(""), eq("chatbot.turn-request"), any(Message.class), any(CorrelationData.class));
        var publisher = new ChatbotOutboxPublisher(outbox, tenants, rabbit);
        ReflectionTestUtils.setField(publisher, "queueName", "chatbot.turn-request");

        publisher.publishPending();

        verify(outbox, never()).markPublished(1L);
        verify(outbox).markPublished(2L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"nack", "interrupted", "timeout", "failure"})
    void anUnconfirmedEventStaysPending(String outcome) throws Exception {
        var outbox = mock(ChatbotOutboxService.class);
        var tenants = mock(TenantService.class);
        var rabbit = mock(RabbitTemplate.class);
        when(tenants.listActiveTenants()).thenReturn(List.of(
                new TenantService.TenantData(7L, "synthetic-a", "fixture", TenantStatus.ACTIVE, null, null, null)));
        when(outbox.pending()).thenReturn(List.of(new ChatbotOutboxService.OutboxEvent(1L, "event", "{}")));
        @SuppressWarnings("unchecked")
        CompletableFuture<CorrelationData.Confirm> future = mock(CompletableFuture.class);
        switch (outcome) {
            case "nack" -> when(future.get(anyLong(), eq(TimeUnit.NANOSECONDS)))
                    .thenReturn(new CorrelationData.Confirm(false, "broker rejected"));
            case "interrupted" -> when(future.get(anyLong(), eq(TimeUnit.NANOSECONDS)))
                    .thenThrow(new InterruptedException());
            case "timeout" -> when(future.get(anyLong(), eq(TimeUnit.NANOSECONDS)))
                    .thenThrow(new TimeoutException());
            case "failure" -> when(future.get(anyLong(), eq(TimeUnit.NANOSECONDS)))
                    .thenThrow(new ExecutionException(new IllegalStateException("private reason")));
            default -> throw new AssertionError(outcome);
        }
        // Let the real correlation future take the broker's outcome; mock the broker wait
        // only for outcomes that would otherwise depend on a wall clock or thread shutdown.
        doAnswer(call -> {
            CorrelationData correlation = call.getArgument(3);
            org.springframework.test.util.ReflectionTestUtils.setField(correlation, "future", future);
            return null;
        }).when(rabbit).send(eq(""), eq("chatbot.turn-request"), any(Message.class), any(CorrelationData.class));
        var publisher = new ChatbotOutboxPublisher(outbox, tenants, rabbit);
        ReflectionTestUtils.setField(publisher, "queueName", "chatbot.turn-request");

        try {
            publisher.publishPending();
            assertThat(Thread.currentThread().isInterrupted()).isEqualTo("interrupted".equals(outcome));
            verify(outbox, never()).markPublished(1L);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void handlesEachTenantInStableOrderAndDoesNotStartWorkWhenInterrupted() {
        var outbox = mock(ChatbotOutboxService.class);
        var tenants = mock(TenantService.class);
        var rabbit = mock(RabbitTemplate.class);
        when(tenants.listActiveTenants()).thenReturn(List.of(
                new TenantService.TenantData(8L, "tenant-b", "B", TenantStatus.ACTIVE, null, null, null),
                new TenantService.TenantData(7L, "tenant-a", "A", TenantStatus.ACTIVE, null, null, null)));
        var seen = new java.util.ArrayList<String>();
        when(outbox.recoverExpiredLeases(any())).thenAnswer(ignored -> {
            seen.add(com.lumie.common.tenant.TenantContextHolder.getRequiredTenant());
            return 0;
        });
        var publisher = new ChatbotOutboxPublisher(outbox, tenants, rabbit);

        publisher.publishPending();
        publisher.publishPending();
        try {
            Thread.currentThread().interrupt();
            publisher.publishPending();
        } finally {
            Thread.interrupted();
        }
        assertThat(seen).containsExactly("tenant-a", "tenant-b", "tenant-a", "tenant-b");
        verifyNoInteractions(rabbit);
    }

    @Test void maintenanceExceptionDetailsNeverEnterPublisherLogs() { assertRedacted(false); }
    @Test void brokerExceptionDetailsNeverEnterPublisherLogs() { assertRedacted(true); }
}
