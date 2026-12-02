package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.lumie.ai.adapter.in.scheduling.AcademyAssistantOutboxPublisher;
import com.lumie.tenant.api.TenantService;
import com.lumie.tenant.api.TenantStatus;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

class AcademyAssistantPublisherPrivacyTest {
    private void assertRedacted(boolean publishFailure) {
        var outbox=mock(AcademyAssistantOutboxService.class);var tenants=mock(TenantService.class);var rabbit=mock(RabbitTemplate.class);
        when(tenants.listActiveTenants()).thenReturn(List.of(new TenantService.TenantData(7L,"synthetic-a","fixture",TenantStatus.ACTIVE,null,null,null)));
        if (publishFailure) {
            when(outbox.pending()).thenReturn(List.of(new AcademyAssistantOutboxService.OutboxEvent(1L,"event-1","{}")));
            when(rabbit.invoke(any())).thenThrow(new IllegalStateException("fixture-private-score-and-authorization"));
        } else when(outbox.recoverExpiredLeases(any())).thenThrow(new IllegalStateException("fixture-private-score-and-authorization"));
        var logger=(Logger)LoggerFactory.getLogger(AcademyAssistantOutboxPublisher.class);
        var appender=new ListAppender<ILoggingEvent>();appender.start();logger.addAppender(appender);
        try {
            new AcademyAssistantOutboxPublisher(outbox,tenants,rabbit).publishPending();
            assertThat(appender.list).isNotEmpty();
            for (var event:appender.list) {
                assertThat(event.getFormattedMessage()).doesNotContain("fixture-private");
                assertThat(event.getThrowableProxy()).isNull();
            }
        } finally { logger.detachAppender(appender);appender.stop(); }
    }
    @Test void maintenanceExceptionDetailsNeverEnterPublisherLogs() { assertRedacted(false); }
    @Test void brokerExceptionDetailsNeverEnterPublisherLogs() { assertRedacted(true); }
}
