package com.lumie.app.assistant.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Test-only cross-repository process bridge. Real HTTP/domain data, scripted meaning model. */
final class SemanticWorkerRunner {
    private SemanticWorkerRunner() {}
    static JsonNode run(ObjectMapper mapper,JsonNode input) throws Exception {
        Path root=Path.of(System.getProperty("lumie.semantic.workerRoot"));
        Path service=root.resolve("services/academy-assistant");
        Path helper=service.resolve("tests/acceptance/semantic_turn_runner.py");
        assertThat(Files.isRegularFile(helper)).as("Worker acceptance bridge exists: %s",helper).isTrue();
        Path python=service.resolve(".venv/bin/python");
        assertThat(Files.isExecutable(python)).as("Prepare the owning runtime with uv sync --frozen --project %s",service).isTrue();
        Path output=Files.createTempFile("lumie-semantic-worker-",".json");
        Path error=Files.createTempFile("lumie-semantic-worker-",".log");
        var builder=new ProcessBuilder(python.toString(),helper.toString()).directory(service.toFile())
                .redirectOutput(output.toFile()).redirectError(error.toFile());
        builder.environment().put("PYTHONPATH",service+java.io.File.pathSeparator+root);
        var process=builder.start();
        try (var stdin=process.getOutputStream()) { mapper.writeValue(stdin,input); }
        boolean ended=process.waitFor(35,TimeUnit.SECONDS);
        if (!ended) process.destroyForcibly();
        assertThat(ended).as("Worker helper completed within its test watchdog; diagnostics: %s",error).isTrue();
        var result=mapper.readTree(output.toFile());
        assertThat(process.exitValue()).as("Worker helper succeeded; fixed diagnostics %s; HTTP timing %s; log %s",result.path("errorCode").asText(),result.path("httpTimings"),error).isZero();
        assertThat(result.path("ok").asBoolean()).isTrue();
        assertThat(result.path("runtime").path("owningEnvironment").asBoolean()).isTrue();
        return result;
    }
}
