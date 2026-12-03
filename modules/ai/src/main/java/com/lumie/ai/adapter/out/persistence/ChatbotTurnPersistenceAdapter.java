package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.application.port.out.ChatbotTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.entity.ChatbotTurn.Status;
import java.time.Instant;
import java.util.Optional;
import com.lumie.common.paging.PageResult;
import com.lumie.common.adapter.paging.SpringPaging;
import com.lumie.common.paging.PageQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ChatbotTurnPersistenceAdapter implements ChatbotTurnPersistencePort {
    private final ChatbotTurnJpaRepository repository;
    @Override public Optional<ChatbotTurn> findById(Long id) { return repository.findById(id); }
    @Override public Optional<ChatbotTurn> findByIdForUpdate(Long id) { return repository.findByIdForUpdate(id); }
    @Override public Optional<ChatbotTurn> findByConversationIdAndIdempotencyKey(Long conversationId,String idempotencyKey) { return repository.findByConversationIdAndIdempotencyKey(conversationId,idempotencyKey); }
    @Override public PageResult<ChatbotTurn> findAllByConversationIdOrderByCreatedAtDesc(Long conversationId,PageQuery pageable) { return SpringPaging.from(repository.findAllByConversationIdOrderByCreatedAtDesc(conversationId, SpringPaging.toPageable(pageable))); }
    @Override public boolean existsByConversationIdAndStatusIn(Long conversationId,Iterable<Status> statuses) { return repository.existsByConversationIdAndStatusIn(conversationId,statuses); }
    @Override
    public void lockAdmission(long tenantId, long ownerId) {
        repository.lockAdmission(tenantId, ownerId);
    }

    @Override public long countByOwnerIdAndCreatedAtAfter(Long ownerId,Instant createdAt) {
        return repository.countByOwnerIdAndCreatedAtAfterAndOriginNot(ownerId,createdAt,ChatbotTurn.Origin.SCHEDULE_DELIVERY);
    }

    @Override public Optional<ChatbotTurn> findLatestInteractive(Long conversationId,Long ownerId) {
        return repository.findFirstByConversationIdAndOwnerIdAndOriginNotOrderByCreatedAtDescIdDesc(
                conversationId,ownerId,ChatbotTurn.Origin.SCHEDULE_DELIVERY);
    }
    @Override public long countByOwnerIdAndStatusIn(Long ownerId,Iterable<Status> statuses) { return repository.countByOwnerIdAndStatusIn(ownerId,statuses); }
    @Override public ChatbotTurn saveAndFlush(ChatbotTurn turn) { return repository.saveAndFlush(turn); }
}
