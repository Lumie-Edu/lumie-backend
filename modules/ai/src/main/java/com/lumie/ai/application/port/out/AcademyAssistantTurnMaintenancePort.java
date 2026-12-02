package com.lumie.ai.application.port.out;

import java.time.Instant;
import java.util.List;

/** Maintenance discovers identities only, then follows the same conversation-before-turn locks. */
public interface AcademyAssistantTurnMaintenancePort extends SemanticTurnPersistencePort {
    record ExpiredTurn(Long id,Long conversationId,Long ownerId) {}
    List<ExpiredTurn> expiredAttempts(Instant now,int limit);
}
