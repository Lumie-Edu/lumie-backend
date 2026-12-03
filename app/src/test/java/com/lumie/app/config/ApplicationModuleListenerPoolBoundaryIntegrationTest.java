package com.lumie.app.config;

import com.lumie.common.tenant.TenantContextHolder;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Timeout;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the same connection sequence as an async Modulith listener followed
 * by a separate event-publication completion transaction. The small pool makes
 * the former nested-REQUIRES_NEW deadlock deterministic without booting the
 * whole monolith or relying on production timing.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@Tag("integration")
class ApplicationModuleListenerPoolBoundaryIntegrationTest {

    private static final int EVENT_COUNT = 12;
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18-alpine")
            .withStartupTimeout(Duration.ofMinutes(2));

    private static AnnotationConfigApplicationContext context;
    private static HikariDataSource dataSource;
    private static JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void startContext() {
        POSTGRES.start();

        context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("pool-boundary-test", Map.of(
                "app.async.worker-count", "2",
                "app.async.queue-capacity", "16"
        )));
        context.register(TestConfiguration.class, ApplicationTaskExecutorConfig.class,
                TenantAwareTaskDecoratorConfig.class);
        context.refresh();

        dataSource = context.getBean("primaryDataSource", HikariDataSource.class);
        jdbcTemplate = context.getBean(JdbcTemplate.class);
        jdbcTemplate.execute("CREATE TABLE event_pool_boundary_work (event_id TEXT PRIMARY KEY)");
        jdbcTemplate.execute("CREATE TABLE event_pool_boundary_completion (event_id TEXT PRIMARY KEY)");
    }

    @AfterAll
    static void closeContext() {
        if (context != null) context.close();
        POSTGRES.stop();
    }

    @Test
    void queuedListenerBurstCompletesWithOneConnectionPerActiveBusinessTransaction() throws Exception {
        dataSource.setMaximumPoolSize(2);
        dataSource.setMinimumIdle(2);
        dataSource.setConnectionTimeout(1_500);

        var gate = context.getBean(PoolBoundaryGate.class);
        var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

        transaction.executeWithoutResult(status -> {
            for (int i = 0; i < EVENT_COUNT; i++) {
                context.publishEvent(new PoolBoundaryEvent("event-" + i));
            }
        });

        assertThat(gate.completed.await(10, TimeUnit.SECONDS))
                .as("all async listener work and completion writes finish")
                .isTrue();
        assertThat(gate.listenerTransactionActive).hasSize(EVENT_COUNT).containsOnly(false);
        assertThat(gate.businessTransactionActive).hasSize(EVENT_COUNT).containsOnly(true);
        assertThat(gate.completionTransactionActive).hasSize(EVENT_COUNT).containsOnly(true);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM event_pool_boundary_work", Integer.class))
                .isEqualTo(EVENT_COUNT);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM event_pool_boundary_completion", Integer.class))
                .isEqualTo(EVENT_COUNT);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAsync
    @EnableTransactionManagement
    static class TestConfiguration {

        @Bean
        HikariDataSource primaryDataSource() {
            var dataSource = new HikariDataSource();
            dataSource.setJdbcUrl(POSTGRES.getJdbcUrl());
            dataSource.setUsername(POSTGRES.getUsername());
            dataSource.setPassword(POSTGRES.getPassword());
            dataSource.setDriverClassName("org.postgresql.Driver");
            dataSource.setPoolName("ListenerBoundaryPool");
            dataSource.setMaximumPoolSize(2);
            dataSource.setMinimumIdle(2);
            dataSource.setConnectionTimeout(1_500);
            return dataSource;
        }

        @Bean
        JdbcTemplate jdbcTemplate(HikariDataSource primaryDataSource) {
            return new JdbcTemplate(primaryDataSource);
        }

        @Bean
        PlatformTransactionManager transactionManager(HikariDataSource primaryDataSource) {
            return new DataSourceTransactionManager(primaryDataSource);
        }

        @Bean
        PoolBoundaryGate poolBoundaryGate() {
            return new PoolBoundaryGate();
        }

        @Bean
        PoolBoundaryWorkService poolBoundaryWorkService(JdbcTemplate jdbcTemplate, PoolBoundaryGate gate) {
            return new PoolBoundaryWorkService(jdbcTemplate, gate);
        }

        @Bean
        PoolBoundaryCompletionService poolBoundaryCompletionService(
                JdbcTemplate jdbcTemplate, PoolBoundaryGate gate) {
            return new PoolBoundaryCompletionService(jdbcTemplate, gate);
        }

        @Bean
        PoolBoundaryListener poolBoundaryListener(
                PoolBoundaryWorkService work, PoolBoundaryCompletionService completion, PoolBoundaryGate gate) {
            return new PoolBoundaryListener(work, completion, gate);
        }
    }

    static class PoolBoundaryListener {
        private final PoolBoundaryWorkService work;
        private final PoolBoundaryCompletionService completion;
        private final PoolBoundaryGate gate;

        PoolBoundaryListener(
                PoolBoundaryWorkService work, PoolBoundaryCompletionService completion, PoolBoundaryGate gate) {
            this.work = work;
            this.completion = completion;
            this.gate = gate;
        }

        @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
        public void on(PoolBoundaryEvent event) {
            gate.listenerTransactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            TenantContextHolder.withinContext("pool-boundary", 7L, () -> {
                work.record(event.eventId());
                return null;
            });
            completion.record(event.eventId());
        }
    }

    static class PoolBoundaryWorkService {
        private final JdbcTemplate jdbcTemplate;
        private final PoolBoundaryGate gate;

        PoolBoundaryWorkService(JdbcTemplate jdbcTemplate, PoolBoundaryGate gate) {
            this.jdbcTemplate = jdbcTemplate;
            this.gate = gate;
        }

        @Transactional
        public void record(String eventId) {
            gate.businessTransactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            jdbcTemplate.update("INSERT INTO event_pool_boundary_work (event_id) VALUES (?)", eventId);

            if (gate.firstWorkers.getCount() > 0) {
                gate.firstWorkers.countDown();
                try {
                    if (!gate.firstWorkers.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Two bounded listener workers did not start together");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while synchronizing listener workers", exception);
                }
            }
        }
    }

    static class PoolBoundaryCompletionService {
        private final JdbcTemplate jdbcTemplate;
        private final PoolBoundaryGate gate;

        PoolBoundaryCompletionService(JdbcTemplate jdbcTemplate, PoolBoundaryGate gate) {
            this.jdbcTemplate = jdbcTemplate;
            this.gate = gate;
        }

        /** Mirrors Modulith's separate REQUIRES_NEW publication-completion write. */
        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void record(String eventId) {
            gate.completionTransactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            jdbcTemplate.update("INSERT INTO event_pool_boundary_completion (event_id) VALUES (?)", eventId);
            gate.completed.countDown();
        }
    }

    record PoolBoundaryEvent(String eventId) {}

    static class PoolBoundaryGate {
        private final CountDownLatch firstWorkers = new CountDownLatch(2);
        private final CountDownLatch completed = new CountDownLatch(EVENT_COUNT);
        private final List<Boolean> listenerTransactionActive = new CopyOnWriteArrayList<>();
        private final List<Boolean> businessTransactionActive = new CopyOnWriteArrayList<>();
        private final List<Boolean> completionTransactionActive = new CopyOnWriteArrayList<>();
    }
}
