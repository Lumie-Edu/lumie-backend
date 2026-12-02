package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import java.util.Optional;

public interface SemanticTurnPersistencePort {
    record TurnIdentity(Long conversationId,Long ownerId) {}
    Optional<TurnIdentity> findIdentity(Long id);
    Optional<ChatbotTurn> lockTurn(Long id);
    Optional<ChatbotConversation> lockConversation(Long id,Long ownerId);
}
