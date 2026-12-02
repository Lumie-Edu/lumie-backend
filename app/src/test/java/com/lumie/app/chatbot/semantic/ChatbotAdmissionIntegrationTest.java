package com.lumie.app.chatbot.semantic;

import static org.assertj.core.api.Assertions.assertThat;

import com.lumie.ai.application.service.ChatbotTurnService;
import com.lumie.common.auth.Role;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.ai.domain.exception.AiException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("integration")
class ChatbotAdmissionIntegrationTest extends SemanticApiTestBase {
    private static final int CONCURRENT_REQUESTS = 6;
    private final ChatbotTurnService turns;

    ChatbotAdmissionIntegrationTest(ChatbotTurnService turns) {
        this.turns = turns;
    }

    @Test
    void concurrentSubmissionsInDifferentConversationsShareTheOwnerLimit() throws Exception {
        List<Long> conversations = new ArrayList<>();
        for (int i = 0; i < CONCURRENT_REQUESTS; i++) {
            conversations.add(asOwner(() -> turns.createConversation(UUID.randomUUID().toString())).conversationId());
        }

        var ready = new CountDownLatch(CONCURRENT_REQUESTS);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(CONCURRENT_REQUESTS)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (var conversationId : conversations) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("Concurrent fixture did not start");
                    }
                    return asOwner(() -> submit(conversationId));
                }));
            }
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            List<Integer> statuses = new ArrayList<>();
            for (var result : results) {
                statuses.add(result.get(20, TimeUnit.SECONDS));
            }
            assertThat(statuses).containsExactlyInAnyOrder(202, 202, 429, 429, 429, 429);
        }
    }

    @Test
    void concurrentConversationCreationReplaysTheSameKey() throws Exception {
        String key = UUID.randomUUID().toString();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        java.util.concurrent.Callable<Long> create = () -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Concurrent fixture did not start");
            }
            return asOwner(() -> turns.createConversation(key)).conversationId();
        };

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(create);
            var second = executor.submit(create);
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(second.get(20, TimeUnit.SECONDS));
        }
    }

    private int submit(long conversationId) {
        try {
            var turn = turns.createTurn(conversationId, UUID.randomUUID().toString(), "현재 학생 수", null);
            assertThat(turn.status()).isEqualTo("PENDING");
            return 202;
        } catch (AiException error) {
            return error.getErrorCode().getStatus();
        }
    }

    private static <T> T asOwner(Supplier<T> action) {
        UserContextHolder.setUserId(910201L);
        UserContextHolder.setUserRole(Role.OWNER);
        try {
            return TenantContextHolder.withinContext("semantic-b", SemanticFixtureDatabase.TENANT_B, action);
        } finally {
            UserContextHolder.clear();
        }
    }
}
