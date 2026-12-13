package com.lumie.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.test.annotation.DirtiesContext.HierarchyMode;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/** Retain shared contexts during an engine run, then close before container shutdown. */
public final class TestContextShutdown implements TestExecutionListener, BeforeAllCallback {
    private static final Set<TestContext> SHARED_CONTEXTS = ConcurrentHashMap.newKeySet();
    private final Set<TestContext> contexts;
    private final boolean recordMetrics;

    public TestContextShutdown() { this.contexts = SHARED_CONTEXTS; this.recordMetrics = true; }

    TestContextShutdown(Set<TestContext> contexts) { this.contexts = contexts; this.recordMetrics = false; }

    @Override
    public void afterTestClass(TestContext testContext) {
        if (testContext.hasApplicationContext()) contexts.add(testContext);
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        context.getRoot().getStore(ExtensionContext.Namespace.create(TestContextShutdown.class))
                .getOrComputeIfAbsent("cleanup", key -> (ExtensionContext.Store.CloseableResource) this::closeContexts,
                        ExtensionContext.Store.CloseableResource.class);
    }

    /** Cucumber runs outside the Jupiter extension lifecycle. */
    public static void closeRemainingContexts() { new TestContextShutdown().closeContexts(); }

    void closeContexts() {
        long started = System.nanoTime();
        int entries = contexts.size();
        int removed = 0;
        RuntimeException failure = null;
        try {
            for (TestContext context : contexts) {
                try {
                    if (context.hasApplicationContext()) {
                        context.markApplicationContextDirty(HierarchyMode.EXHAUSTIVE);
                        removed++;
                    }
                } catch (RuntimeException error) {
                    if (failure == null) failure = error;
                    else failure.addSuppressed(error);
                }
            }
        } finally {
            contexts.clear();
            String reportPath = System.getProperty("lumie.test.contextCleanupReport");
            if (recordMetrics && reportPath != null) {
                try {
                    Path output = Path.of(reportPath);
                    Files.createDirectories(output.getParent());
                    Files.writeString(output, String.format("{\"entries\":%d,\"cache_removals\":%d,\"milliseconds\":%d}%n",
                            entries, removed, (System.nanoTime() - started) / 1_000_000),
                            StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                } catch (IOException error) {
                    System.err.println("Unable to record test context cleanup timing");
                }
            }
        }
        if (failure != null) throw failure;
    }
}
