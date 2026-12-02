package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/** Aggregate persistence boundary; transaction and lock policy remain caller-owned. */
public interface AcademyAssistantTurnPersistencePort {
    Optional<AcademyAssistantTurn> findById(Long id);
    Optional<AcademyAssistantTurn> findByIdForUpdate(Long id);
    Optional<AcademyAssistantTurn> findLatestInteractive(Long conversationId, Long ownerId);
    Optional<AcademyAssistantTurn> findByConversationIdAndIdempotencyKey(Long conversationId,String idempotencyKey);
    Page<AcademyAssistantTurn> findAllByConversationIdOrderByCreatedAtDesc(Long conversationId,Pageable pageable);
    boolean existsByConversationIdAndStatusIn(Long conversationId,Iterable<String> statuses);
    void lockAdmission(long tenantId, long ownerId);
    long countByOwnerIdAndCreatedAtAfter(Long ownerId,Instant createdAt);
    long countByOwnerIdAndStatusIn(Long ownerId,Iterable<String> statuses);
    AcademyAssistantTurn saveAndFlush(AcademyAssistantTurn turn);
}
