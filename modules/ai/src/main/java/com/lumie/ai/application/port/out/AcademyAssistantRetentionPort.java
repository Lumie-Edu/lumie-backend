package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AcademyAssistantRetentionPort {
    List<Long> candidates(Instant now,int limit);
    Optional<AcademyAssistantConversation> lockConversation(Long id);
    List<Long> obsoleteTurns(Long conversationId,Instant now,int limit);
    Optional<AcademyAssistantTurn> lockTurn(Long id);
    void deleteConversation(AcademyAssistantConversation conversation);
}
