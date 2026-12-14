package com.lumie.app.config;

import com.lumie.exam.adapter.in.messaging.OmrTemplateAnalysisCallbackListener;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OmrTemplateRabbitListenerFactoryTest {
    @Test
    void optionalTemplateQueueDoesNotChangeExistingFatalQueuePolicy() throws Exception {
        var configuration = new RabbitMqConfig();
        var connection = mock(ConnectionFactory.class);
        var converter = mock(MessageConverter.class);
        var defaultFactory = configuration.rabbitListenerContainerFactory(connection, converter, true, true);
        var templateFactory = configuration.omrTemplateRabbitListenerContainerFactory(connection, converter, true);
        assertThat(templateFactory).isNotSameAs(defaultFactory);
        assertThat(ReflectionTestUtils.getField(defaultFactory, "missingQueuesFatal")).isEqualTo(true);
        assertThat(ReflectionTestUtils.getField(templateFactory, "missingQueuesFatal")).isEqualTo(false);
        var listener = OmrTemplateAnalysisCallbackListener.class.getMethod("handle",
                com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.class)
                .getAnnotation(RabbitListener.class);
        assertThat(listener.containerFactory()).isEqualTo("omrTemplateRabbitListenerContainerFactory");
    }
}
