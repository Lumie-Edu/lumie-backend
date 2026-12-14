package com.lumie.exam.adapter.out.messaging;

import com.lumie.exam.application.dto.message.OmrTemplateAnalysisMessage;
import com.lumie.exam.application.event.OmrTemplateAnalysisRequestedEvent;
import com.lumie.messaging.config.RabbitMqConstants;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class OmrTemplateRequestForwarderTest {
    @Test
    void sendsVersionedRequestOnSeparateTemplateRoute() {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        var forwarder = new JobRequestForwarder(rabbit);
        var event = new OmrTemplateAnalysisRequestedEvent(1L, 2L, "academy-a", "a".repeat(64));
        forwarder.onOmrTemplateAnalysisRequested(event);
        verify(rabbit).convertAndSend(RabbitMqConstants.LUMIE_COMMANDS_EXCHANGE,
                RabbitMqConstants.OMR_TEMPLATE_REQUEST_ROUTING_KEY,
                new OmrTemplateAnalysisMessage(1L, 2L, "academy-a", "a".repeat(64), 1));
    }
}
