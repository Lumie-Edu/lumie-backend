package com.lumie.app.chatbot.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SemanticWorkerRunnerTest {
    @TempDir Path directory;
    private final ObjectMapper mapper = new ObjectMapper();

    private SemanticWorkerRunner.Bridge bridge(Duration timeout) throws Exception {
        Path helper = directory.resolve("helper.py");
        Files.writeString(helper, """
                import asyncio, os
                calls = 0
                def verified_runtime():
                    return {"owningEnvironment": True}
                async def execute(data, *, http_trace):
                    global calls
                    calls += 1
                    if data.get("fail"):
                        raise ValueError("private-input-must-not-be-emitted")
                    if data.get("sleep"):
                        await asyncio.sleep(10)
                    print("non-protocol output is redirected")
                    return {"ok": True, "value": data.get("value"), "calls": calls, "pid": os.getpid()}
                """);
        return new SemanticWorkerRunner.Bridge("python3", helper, directory, directory.toString(), timeout);
    }

    @Test
    void reusesInterpreterWithIndependentJsonInputs() throws Exception {
        try (var worker = bridge(Duration.ofSeconds(5))) {
            var first = worker.exchange(mapper, mapper.readTree("{\"value\":\"first\"}"));
            var second = worker.exchange(mapper, mapper.readTree("{\"value\":\"second\"}"));
            assertThat(first.path("pid")).isEqualTo(second.path("pid"));
            assertThat(second.path("calls").asInt()).isEqualTo(2);
            assertThat(second.path("value").asText()).isEqualTo("second");
            assertThat(second.path("runtime").path("owningEnvironment").asBoolean()).isTrue();
        }
    }

    @Test
    void failedRequestUsesFixedDiagnosticsAndDoesNotPoisonFollowingInput() throws Exception {
        try (var worker = bridge(Duration.ofSeconds(5))) {
            var failed = worker.exchange(mapper, mapper.readTree("{\"fail\":true}"));
            assertThat(failed.path("ok").asBoolean()).isFalse();
            assertThat(failed.path("errorCode").asText()).isEqualTo("ValueError");
            assertThat(failed.toString()).doesNotContain("private-input");
            var next = worker.exchange(mapper, mapper.readTree("{\"value\":\"next\"}"));
            assertThat(next.path("ok").asBoolean()).isTrue();
            assertThat(next.path("value").asText()).isEqualTo("next");
        }
    }

    @Test
    void watchdogAlsoBoundsWritingToAHelperThatNeverReads() throws Exception {
        Path helper = directory.resolve("blocked.py");
        Files.writeString(helper, "import time; time.sleep(10)\n");
        try (var worker = new SemanticWorkerRunner.Bridge("python3", helper, directory, directory.toString(), Duration.ofMillis(500))) {
            var largeInput = mapper.createObjectNode().put("value", "x".repeat(2_000_000));
            assertThatThrownBy(() -> worker.exchange(mapper, largeInput)).isInstanceOf(TimeoutException.class);
            assertThat(worker.isAlive()).isFalse();
        }
    }

    @Test
    void timeoutKillsTheInterpreterAndReleasesTheReader() throws Exception {
        try (var worker = bridge(Duration.ofMillis(500))) {
            assertThatThrownBy(() -> worker.exchange(mapper, mapper.readTree("{\"sleep\":true}")))
                    .isInstanceOf(TimeoutException.class);
            assertThat(worker.isAlive()).isFalse();
        }
    }
}
