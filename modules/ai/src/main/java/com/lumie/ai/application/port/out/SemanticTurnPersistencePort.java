package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import java.util.Optional;

public interface SemanticTurnPersistencePort {
    record TurnIdentity(Long conversationId,Long ownerId) {}
    Optional<TurnIdentity> findIdentity(Long id);
    Optional<AcademyAssistantTurn> lockTurn(Long id);
    Optional<AcademyAssistantConversation> lockConversation(Long id,Long ownerId);
}
