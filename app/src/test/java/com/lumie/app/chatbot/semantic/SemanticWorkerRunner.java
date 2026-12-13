package com.lumie.app.chatbot.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Real Worker code and HTTP with one interpreter per test JVM, isolated runtimes per call. */
final class SemanticWorkerRunner {
    private static Bridge bridge;

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(SemanticWorkerRunner::closeBridge, "semantic-worker-shutdown"));
    }

    private SemanticWorkerRunner() {}

    static synchronized JsonNode run(ObjectMapper mapper, JsonNode input) throws Exception {
        if (bridge == null || !bridge.isAlive()) {
            closeBridge();
            Path root = Path.of(System.getProperty("lumie.semantic.workerRoot"));
            Path service = root.resolve("services/chatbot");
            Path helper = service.resolve("tests/acceptance/semantic_turn_runner.py");
            Path python = service.resolve(".venv/bin/python");
            assertThat(Files.isRegularFile(helper)).as("Worker acceptance bridge exists: %s", helper).isTrue();
            assertThat(Files.isExecutable(python)).as("Prepare the owning runtime with uv sync --frozen --project %s", service).isTrue();
            bridge = new Bridge(python.toString(), helper, service,
                    service + java.io.File.pathSeparator + root, Duration.ofSeconds(35));
        }
        try {
            JsonNode result = bridge.exchange(mapper, input);
            assertThat(result.path("ok").asBoolean()).as("Worker helper succeeded; fixed diagnostics %s; HTTP timing %s; log %s",
                    result.path("errorCode").asText(), result.path("httpTimings"), bridge.errorLog).isTrue();
            assertThat(result.path("runtime").path("owningEnvironment").asBoolean()).isTrue();
            return result;
        } catch (Exception | AssertionError failure) {
            closeBridge();
            throw failure;
        }
    }

    private static synchronized void closeBridge() {
        if (bridge != null) {
            bridge.close();
            bridge = null;
        }
    }

    static final class Bridge implements AutoCloseable {
        private final Process process;
        private final BufferedReader reader;
        private final BufferedWriter writer;
        private final ExecutorService responses;
        private final Duration timeout;
        private final Path launcher;
        final Path errorLog;

        Bridge(String python, Path helper, Path workingDirectory, String pythonPath, Duration timeout) throws IOException {
            this.timeout = timeout;
            launcher = Files.createTempFile("lumie-semantic-server-", ".py");
            errorLog = Files.createTempFile("lumie-semantic-server-", ".log");
            try (var resource = SemanticWorkerRunner.class.getResourceAsStream("/semantic_worker_server.py")) {
                if (resource == null) throw new IOException("Missing semantic Worker server resource");
                Files.copy(resource, launcher, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            var builder = new ProcessBuilder(python, "-u", launcher.toString(), helper.toString())
                    .directory(workingDirectory.toFile()).redirectError(errorLog.toFile());
            builder.environment().put("PYTHONPATH", pythonPath);
            process = builder.start();
            reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            responses = Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "semantic-worker-response");
                thread.setDaemon(true);
                return thread;
            });
        }

        boolean isAlive() { return process.isAlive(); }

        synchronized JsonNode exchange(ObjectMapper mapper, JsonNode input) throws Exception {
            String request = mapper.writeValueAsString(input);
            var response = responses.submit(() -> {
                writer.write(request);
                writer.newLine();
                writer.flush();
                return reader.readLine();
            });
            try {
                String line = response.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                if (line == null) throw new IOException("Worker helper exited; diagnostics: " + errorLog);
                try {
                    return mapper.readTree(line);
                } catch (IOException invalid) {
                    throw new IOException("Invalid Worker bridge response; diagnostics: " + errorLog);
                }
            } catch (Exception failure) {
                response.cancel(true);
                close();
                throw failure;
            }
        }

        @Override
        public void close() {
            process.destroy();
            try {
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    process.waitFor(2, TimeUnit.SECONDS);
                }
            } catch (InterruptedException interrupted) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            } finally {
                responses.shutdownNow();
                try { reader.close(); } catch (IOException ignored) { /* The process may already have closed its pipes. */ }
                try { writer.close(); } catch (IOException ignored) { /* The process may already have closed its pipes. */ }
                try { Files.deleteIfExists(launcher); } catch (IOException ignored) { /* Keep diagnostics on cleanup failure. */ }
            }
        }
    }
}
