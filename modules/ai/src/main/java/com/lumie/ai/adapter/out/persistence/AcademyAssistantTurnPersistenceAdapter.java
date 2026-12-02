package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.application.port.out.AcademyAssistantTurnPersistencePort;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class AcademyAssistantTurnPersistenceAdapter implements AcademyAssistantTurnPersistencePort {
    private final AcademyAssistantTurnJpaRepository repository;
    @Override public Optional<AcademyAssistantTurn> findById(Long id) { return repository.findById(id); }
    @Override public Optional<AcademyAssistantTurn> findByIdForUpdate(Long id) { return repository.findByIdForUpdate(id); }
    @Override public Optional<AcademyAssistantTurn> findByConversationIdAndIdempotencyKey(Long conversationId,String idempotencyKey) { return repository.findByConversationIdAndIdempotencyKey(conversationId,idempotencyKey); }
    @Override public Page<AcademyAssistantTurn> findAllByConversationIdOrderByCreatedAtDesc(Long conversationId,Pageable pageable) { return repository.findAllByConversationIdOrderByCreatedAtDesc(conversationId,pageable); }
    @Override public boolean existsByConversationIdAndStatusIn(Long conversationId,Iterable<String> statuses) { return repository.existsByConversationIdAndStatusIn(conversationId,statuses); }
    @Override
    public void lockAdmission(long tenantId, long ownerId) {
        repository.lockAdmission(tenantId, ownerId);
    }

    @Override public long countByOwnerIdAndCreatedAtAfter(Long ownerId,Instant createdAt) {
        return repository.countByOwnerIdAndCreatedAtAfterAndOriginNot(ownerId,createdAt,AcademyAssistantTurn.Origin.SCHEDULE_DELIVERY);
    }

    @Override public Optional<AcademyAssistantTurn> findLatestInteractive(Long conversationId,Long ownerId) {
        return repository.findFirstByConversationIdAndOwnerIdAndOriginNotOrderByCreatedAtDescIdDesc(
                conversationId,ownerId,AcademyAssistantTurn.Origin.SCHEDULE_DELIVERY);
    }
    @Override public long countByOwnerIdAndStatusIn(Long ownerId,Iterable<String> statuses) { return repository.countByOwnerIdAndStatusIn(ownerId,statuses); }
    @Override public AcademyAssistantTurn saveAndFlush(AcademyAssistantTurn turn) { return repository.saveAndFlush(turn); }
}
