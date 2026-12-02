package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.application.port.out.ChatbotTurnMaintenancePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SemanticTurnPersistenceAdapter implements ChatbotTurnMaintenancePort {
    private final ChatbotTurnJpaRepository turns;
    private final ChatbotConversationJpaRepository conversations;
    @Override public java.util.List<ExpiredTurn> expiredAttempts(java.time.Instant now,int limit) {
        if (limit<1 || limit>100) throw new IllegalArgumentException("Recovery batch must be between 1 and 100");
        return turns.findExpiredIdentities(now,org.springframework.data.domain.PageRequest.of(0,limit)).stream()
                .map(row -> new ExpiredTurn(row.getTurnId(),row.getConversationId(),row.getOwnerId())).toList();
    }

    @Override public Optional<TurnIdentity> findIdentity(Long id) {
        return turns.findIdentityById(id).map(identity -> new TurnIdentity(identity.getConversationId(),identity.getOwnerId()));
    }
    @Override public Optional<ChatbotTurn> lockTurn(Long id) {
        return turns.findByIdForUpdate(id);
    }
    @Override public Optional<ChatbotConversation> lockConversation(Long id,Long ownerId) {
        return conversations.findByIdAndOwnerIdForUpdate(id,ownerId);
    }
}
