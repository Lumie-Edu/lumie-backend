package com.lumie.app.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class ApplicationTaskExecutorConfigTest {
    @Test void namedDefaultWinsWithAnotherExecutorAndPreservesThenClearsTenantContext() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(ApplicationTaskExecutorConfig.class,
                TenantAwareTaskDecoratorConfig.class, OtherExecutorConfig.class)) {
            var probe = context.getBean(Probe.class);
            TenantContextHolder.setTenant("tenant-a");
            TenantContextHolder.setTenantId(7L);
            UserContextHolder.setUserId(41L);
            var first = probe.snapshot().get(5, TimeUnit.SECONDS);
            assertThat(first.thread()).startsWith("application-async-");
            assertThat(first.tenant()).isEqualTo("tenant-a");
            assertThat(first.user()).isEqualTo(41L);
            TenantContextHolder.clear();
            UserContextHolder.clear();
            for (int i = 0; i < 4; i++) {
                var next = probe.snapshot().get(5, TimeUnit.SECONDS);
                assertThat(next.tenant()).isNull();
                assertThat(next.user()).isNull();
            }
        } finally {
            TenantContextHolder.clear();
            UserContextHolder.clear();
        }
    }

    @Test void burstQueuesWorkInsteadOfStartingOneDatabaseContenderPerEvent() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(ApplicationTaskExecutorConfig.class,
                TenantAwareTaskDecoratorConfig.class)) {
            var executor = context.getBean("taskExecutor", ThreadPoolTaskExecutor.class);
            var started = new CountDownLatch(2);
            var release = new CountDownLatch(1);
            var done = new CountDownLatch(12);
            var active = new AtomicInteger();
            var peak = new AtomicInteger();
            try {
                for (int i = 0; i < 12; i++) executor.execute(() -> {
                    peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                    started.countDown();
                    try { release.await(5, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    finally { active.decrementAndGet(); done.countDown(); }
                });
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(executor.getThreadPoolExecutor().getQueue()).hasSize(10);
                assertThat(peak.get()).isEqualTo(2);
            } finally { release.countDown(); }
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Configuration
    @EnableAsync
    static class OtherExecutorConfig {
        @Bean SimpleAsyncTaskExecutor aiChatExecutor() { return new SimpleAsyncTaskExecutor("other-"); }
        @Bean Probe probe() { return new Probe(); }
    }
    static class Probe {
        @Async
        public CompletableFuture<Snapshot> snapshot() {
            return CompletableFuture.completedFuture(new Snapshot(Thread.currentThread().getName(),
                    TenantContextHolder.getTenant(), UserContextHolder.getUserId()));
        }
    }
    record Snapshot(String thread, String tenant, Long user) {}
}
