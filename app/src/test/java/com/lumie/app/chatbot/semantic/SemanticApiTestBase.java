package com.lumie.app.chatbot.semantic;

import com.lumie.ai.adapter.in.scheduling.ChatbotOutboxPublisher;
import com.lumie.ai.adapter.in.scheduling.ChatbotRetentionScheduler;
import com.lumie.app.AppDependencyContainers;
import com.lumie.app.LumieApplication;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;

/** Real domain services, migrations, restricted pools, authentication and internal HMAC. */
@SpringBootTest(classes = LumieApplication.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
abstract class SemanticApiTestBase {
    // All cached contexts share this database. A scheduler in any of them can
    // consume an expired lease before a maintenance test calls recovery.
    @MockitoBean private ChatbotOutboxPublisher publisher;
    @MockitoBean private ChatbotRetentionScheduler scheduler;

    static final String HMAC_SECRET = "semantic-acceptance-only-secret-32-bytes";
    static final SemanticFixtureDatabase DATABASE;
    static final GenericContainer<?> REDIS = AppDependencyContainers.redis();
    static final GenericContainer<?> RABBIT = AppDependencyContainers.rabbitMq();

    static {
        var services = org.testcontainers.lifecycle.Startables.deepStart(java.util.stream.Stream.of(REDIS, RABBIT));
        DATABASE = migratedDatabase();
        services.join();
    }

    private static SemanticFixtureDatabase migratedDatabase() {
        try {
            var database = new SemanticFixtureDatabase();
            database.seedPeople();
            database.seedDomainData();
            return database;
        } catch (Exception error) {
            throw new ExceptionInInitializerError(error);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        for (String pool : new String[]{"primary", "readonly"}) {
            registry.add("app.datasource." + pool + ".url", DATABASE::jdbcUrl);
            registry.add("app.datasource." + pool + ".username", () -> "lumie_app");
            registry.add("app.datasource." + pool + ".password", DATABASE::applicationPassword);
        }
        // The fixture already ran the full Flyway chain as postgres before app startup.
        registry.add("spring.flyway.enabled", () -> false);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("lumie.security.runtime-role-guard.enabled", () -> true);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", () -> RABBIT.getMappedPort(5672));
        registry.add("spring.rabbitmq.username", () -> "guest");
        registry.add("spring.rabbitmq.password", () -> "guest");
        registry.add("spring.rabbitmq.virtual-host", () -> "/");
        registry.add("lumie.rabbitmq.listener-auto-startup", () -> false);
        registry.add("lumie.rabbitmq.missing-queues-fatal", () -> false);
        registry.add("spring.modulith.events.republish-outstanding-events-on-restart", () -> false);
        registry.add("spring.modulith.events.jdbc.schema-initialization.enabled", () -> false);
        registry.add("session.expiration", () -> 604800);
        registry.add("tenant.edge.root-hosts", () -> "localhost");
        registry.add("lumie.internal.hmac-secret", () -> HMAC_SECRET);
        // The separate scripted acceptance harness still exercises the legacy signing format.
        registry.add("lumie.internal.allow-legacy-chatbot-signing", () -> true);
        registry.add("lumie.ai.chatbot.enabled", () -> true);
        registry.add("lumie.ai.chatbot.page-size", () -> 2);
        registry.add("lumie.services.grading.url", () -> "http://localhost:8001");
        registry.add("lumie.services.report.url", () -> "http://localhost:8002");
        registry.add("telegram.bot-token", () -> "fixture-only");
        registry.add("paddle.api-key", () -> "fixture-only");
        registry.add("paddle.webhook-secret", () -> "fixture-only");
        registry.add("minio.endpoint", () -> "http://localhost:9000");
        registry.add("minio.external-endpoint", () -> "http://localhost:9000");
        registry.add("minio.access-key", () -> "fixture-only");
        registry.add("minio.secret-key", () -> "fixture-only");
    }
}
