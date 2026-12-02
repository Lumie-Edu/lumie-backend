package com.lumie.ai.application.service;

import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import java.time.Instant;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Shared conversation-before-turn locking and immutable attempt checks; never renews a lease. */
@Component
final class SemanticAttemptFence {
    private final SemanticTurnPersistencePort persistence;
    SemanticAttemptFence(SemanticTurnPersistencePort persistence) { this.persistence=Objects.requireNonNull(persistence); }
    ChatbotTurn lock(Long turnId) {
        var identity=persistence.findIdentity(turnId).orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_NOT_FOUND));
        var conversation=persistence.lockConversation(identity.conversationId(),identity.ownerId()).orElseThrow(SemanticAttemptFence::denied);
        if (!conversation.getId().equals(identity.conversationId()) || !conversation.getOwnerId().equals(identity.ownerId())
                || !conversation.getExpiresAt().isAfter(Instant.now())) throw denied();
        var turn=persistence.lockTurn(turnId).orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_NOT_FOUND));
        if (!turn.getOwnerId().equals(identity.ownerId()) || !turn.getConversation().getId().equals(identity.conversationId())
                || !turn.getConversation().getOwnerId().equals(turn.getOwnerId())) throw denied();
        return turn;
    }
    void requireAttempt(ChatbotTurn turn,int generation,String token) {
        if (!turn.ownsAttempt(generation,token,Instant.now())) throw new AiException(AiErrorCode.STALE_ASSISTANT_ATTEMPT);
    }
    private static AiException denied() { return new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED); }
}
