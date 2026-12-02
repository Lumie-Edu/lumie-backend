package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.application.port.out.AcademyAssistantRetentionPort;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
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
public class AcademyAssistantRetentionAdapter implements AcademyAssistantRetentionPort {
    private final AcademyAssistantConversationJpaRepository conversations;
    private final AcademyAssistantTurnJpaRepository turns;
    @Override public List<Long> candidates(Instant now,int limit) { return conversations.findRetentionIds(now,limit); }
    @Override public Optional<AcademyAssistantConversation> lockConversation(Long id) { return conversations.lockForMaintenance(id); }
    @Override public List<Long> obsoleteTurns(Long id,Instant now,int limit) { return turns.findObsoleteIds(id,now,limit); }
    @Override public Optional<AcademyAssistantTurn> lockTurn(Long id) { return turns.findByIdForUpdate(id); }
    @Override public void deleteConversation(AcademyAssistantConversation conversation) { conversations.delete(conversation); }
}
