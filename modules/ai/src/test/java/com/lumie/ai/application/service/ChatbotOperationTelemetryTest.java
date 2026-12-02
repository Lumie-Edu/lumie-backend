package com.lumie.ai.application.service;

import com.lumie.ai.application.service.ChatbotOperationTelemetry.Stage;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatbotOperationTelemetryTest {
    @Test
    void measuresStageAndErrorCodeWithoutUsingTheErrorMessageAsATag() {
        var registry = new SimpleMeterRegistry();
        try {
            var telemetry = new ChatbotOperationTelemetry(registry);
            assertThat(telemetry.measure(Stage.CLAIM, () -> "claim-result")).isEqualTo("claim-result");

            var code = AiErrorCode.STALE_ASSISTANT_ATTEMPT;
            assertThatThrownBy(() -> telemetry.measure(Stage.READ, () -> {
                throw new AiException(code, "synthetic private message");
            })).isInstanceOf(AiException.class);

            assertThat(registry.get("chatbot.backend.stage.duration").tags("stage", "claim", "outcome", "ok")
                    .timer().count()).isEqualTo(1);
            assertThat(registry.get("chatbot.backend.stage.duration").tags("stage", "read", "outcome", code.getCode())
                    .timer().count()).isEqualTo(1);

            var internal = new IllegalStateException("internal reason stays outside tags");
            assertThatThrownBy(() -> telemetry.measure(Stage.PREPARE, () -> { throw internal; })).isSameAs(internal);
            assertThat(registry.get("chatbot.backend.stage.duration").tags("stage", "prepare", "outcome", "failure")
                    .timer().count()).isEqualTo(1);
        } finally {
            registry.close();
        }
    }
}
