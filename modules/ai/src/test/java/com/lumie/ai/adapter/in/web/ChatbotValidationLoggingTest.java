package com.lumie.ai.adapter.in.web;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.lumie.ai.application.service.ChatbotScheduleService;
import com.lumie.ai.application.service.ChatbotTurnService;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatbotValidationLoggingTest {

    @ParameterizedTest
    @CsvSource({"turns,message", "schedules,text"})
    void logsTheInvalidFieldWithoutTheRejectedText(String endpoint, String field) throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(
                        new ChatbotController(mock(ChatbotTurnService.class), null, true),
                        new ChatbotScheduleController(mock(ChatbotScheduleService.class), true))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        var logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);

        String privateText = "SYNTHETIC_PRIVATE_CHATBOT_TEXT";
        String body = """
                {"%s":"%s","dayOfWeek":1,"hour":9,"minute":0}
                """.formatted(field, privateText.repeat(100));

        try {
            mvc.perform(post("/v1/chatbot/conversations/1/" + endpoint)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Idempotency-Key", "validation-check")
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.violations[0].field").value(field));
            assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                    .anySatisfy(message -> assertThat(message).contains("Validation failed", CommonErrorCode.VALIDATION_ERROR.getCode(), field))
                    .allSatisfy(message -> assertThat(message).doesNotContain(privateText));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
