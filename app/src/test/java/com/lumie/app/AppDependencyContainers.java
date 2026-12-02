package com.lumie.app;

import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/** Standard Redis and RabbitMQ fixtures for full application tests. */
public final class AppDependencyContainers {
    private static final Duration STARTUP_TIMEOUT = Duration.ofMinutes(3);

    private AppDependencyContainers() {
    }

    public static GenericContainer<?> redis() {
        return new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                .withExposedPorts(6379)
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1))
                .withStartupTimeout(STARTUP_TIMEOUT);
    }

    public static GenericContainer<?> rabbitMq() {
        return new GenericContainer<>(DockerImageName.parse("rabbitmq:3-alpine"))
                .withExposedPorts(5672)
                .withEnv("RABBITMQ_DEFAULT_USER", "guest")
                .withEnv("RABBITMQ_DEFAULT_PASS", "guest")
                .withEnv("RABBITMQ_SERVER_ADDITIONAL_ERL_ARGS", "-setcookie lumie-app-test-fixture")
                .waitingFor(Wait.forLogMessage(".*Server startup complete.*\\n", 1))
                .withStartupTimeout(STARTUP_TIMEOUT);
    }
}
