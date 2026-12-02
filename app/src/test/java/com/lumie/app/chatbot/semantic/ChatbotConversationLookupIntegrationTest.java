package com.lumie.app.chatbot.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lumie.ai.application.service.ChatbotTurnService;
import com.lumie.common.auth.Role;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("integration")
class ChatbotConversationLookupIntegrationTest extends SemanticApiTestBase {
    private final ChatbotTurnService turns;

    ChatbotConversationLookupIntegrationTest(ChatbotTurnService turns) {
        this.turns = turns;
    }

    @Test
    @DisplayName("ATDD-US1-001:example-001 chatbot conversation lookup")
    void onlyTheOwnerCanListANonExpiredConversation() throws Exception {
        long owner = 910101L;
        long instructor = 910103L;
        long expired = asActor(owner, Role.OWNER, this::createConversation);
        long other = asActor(instructor, Role.INSTRUCTOR, this::createConversation);
        long current = asActor(owner, Role.OWNER, this::createConversation);

        try (var connection = DATABASE.adminConnection();
             var update = connection.prepareStatement("""
                     UPDATE chatbot_conversations SET expires_at = now() - interval '1 second' WHERE id = ?
                     """)) {
            update.setLong(1, expired);
            assertThat(update.executeUpdate()).isEqualTo(1);
        }

        asActor(owner, Role.OWNER, () -> {
            assertThat(turns.listConversations(0, 50).items())
                    .extracting(ChatbotTurnService.ConversationItem::conversationId)
                    .contains(current)
                    .doesNotContain(expired, other);
            assertThat(turns.listConversations(0, 1).items())
                    .extracting(ChatbotTurnService.ConversationItem::conversationId)
                    .containsExactly(current);
            assertThat(turns.getConversation(current).conversationId()).isEqualTo(current);
            assertThatThrownBy(() -> turns.getConversation(expired))
                    .isInstanceOfSatisfying(AiException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(AiErrorCode.CONVERSATION_NOT_FOUND));
            assertThat(turns.listTurns(current, 0, 10).items()).isEmpty();
            assertThatThrownBy(() -> turns.listTurns(expired, 0, 10))
                    .isInstanceOfSatisfying(AiException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(AiErrorCode.CONVERSATION_NOT_FOUND));
            return null;
        });
        asActor(instructor, Role.INSTRUCTOR, () -> {
            assertThatThrownBy(() -> turns.getConversation(current))
                    .isInstanceOfSatisfying(AiException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(AiErrorCode.CONVERSATION_NOT_FOUND));
            assertThatThrownBy(() -> turns.listTurns(current, 0, 10))
                    .isInstanceOfSatisfying(AiException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(AiErrorCode.CONVERSATION_NOT_FOUND));
            return null;
        });
    }

    private long createConversation() {
        return turns.createConversation(UUID.randomUUID().toString()).conversationId();
    }

    private static <T> T asActor(long accountId, Role role, Supplier<T> action) {
        UserContextHolder.setUserId(accountId);
        UserContextHolder.setUserRole(role);
        try {
            return TenantContextHolder.withinContext("semantic-a", SemanticFixtureDatabase.TENANT_A, action);
        } finally {
            UserContextHolder.clear();
        }
    }
}
