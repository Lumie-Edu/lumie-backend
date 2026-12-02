package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.application.port.out.ChatbotRetentionPort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
public class ChatbotRetentionAdapter implements ChatbotRetentionPort {
    private final ChatbotConversationJpaRepository conversations;
    private final ChatbotTurnJpaRepository turns;
    @Override public List<Long> candidates(Instant now,int limit) { return conversations.findRetentionIds(now,limit); }
    @Override public Optional<ChatbotConversation> lockConversation(Long id) { return conversations.lockForMaintenance(id); }
    @Override public List<Long> obsoleteTurns(Long id,Instant now,int limit) { return turns.findObsoleteIds(id,now,limit); }
    @Override public Optional<ChatbotTurn> lockTurn(Long id) { return turns.findByIdForUpdate(id); }
    @Override public void deleteConversation(ChatbotConversation conversation) { conversations.delete(conversation); }
}
