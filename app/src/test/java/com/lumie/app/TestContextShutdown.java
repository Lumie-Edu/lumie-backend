package com.lumie.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.annotation.DirtiesContext.HierarchyMode;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/** Retain contexts across every engine/Suite, then close at the outermost launcher session end. */
public final class TestContextShutdown implements TestExecutionListener, LauncherSessionListener {
    private static final Set<TestContext> SHARED_CONTEXTS = ConcurrentHashMap.newKeySet();
    private static final AtomicInteger SHARED_SESSIONS = new AtomicInteger();
    private final Set<TestContext> contexts;
    private final AtomicInteger sessions;
    private final boolean recordMetrics;

    public TestContextShutdown() { this.contexts = SHARED_CONTEXTS; this.sessions = SHARED_SESSIONS; this.recordMetrics = true; }

    TestContextShutdown(Set<TestContext> contexts) { this.contexts = contexts; this.sessions = new AtomicInteger(); this.recordMetrics = false; }

    @Override
    public void afterTestClass(TestContext testContext) {
        if (testContext.hasApplicationContext()) contexts.add(testContext);
    }

    @Override
    public void launcherSessionOpened(LauncherSession session) { sessions.incrementAndGet(); }

    @Override
    public void launcherSessionClosed(LauncherSession session) {
        if (sessions.updateAndGet(count -> Math.max(0, count - 1)) == 0) closeContexts();
    }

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
