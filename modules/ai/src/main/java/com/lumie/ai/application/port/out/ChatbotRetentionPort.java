package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ChatbotRetentionPort {
    List<Long> candidates(Instant now,int limit);
    Optional<ChatbotConversation> lockConversation(Long id);
    List<Long> obsoleteTurns(Long conversationId,Instant now,int limit);
    Optional<ChatbotTurn> lockTurn(Long id);
    void deleteConversation(ChatbotConversation conversation);
}
