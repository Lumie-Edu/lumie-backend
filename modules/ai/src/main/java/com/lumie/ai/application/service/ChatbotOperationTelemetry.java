package com.lumie.ai.application.service;

import com.lumie.ai.domain.exception.AiException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Locale;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ChatbotOperationTelemetry {

    private final MeterRegistry meters;

    public enum Stage { CLAIM, IDENTITY_HINTS, SELECT, PREPARE, READ, CONCLUDE, COMPLETE }

    public <T> T measure(Stage stage, Supplier<T> operation) {
        var sample = Timer.start(meters);
        String outcome = "ok";
        try {
            return operation.get();
        } catch (AiException error) {
            outcome = error.getErrorCode().getCode();
            throw error;
        } catch (RuntimeException error) {
            outcome = "failure";
            throw error;
        } finally {
            sample.stop(meters.timer("chatbot.backend.stage.duration", "stage",
                    stage.name().toLowerCase(Locale.ROOT), "outcome", outcome));
        }
    }
}
