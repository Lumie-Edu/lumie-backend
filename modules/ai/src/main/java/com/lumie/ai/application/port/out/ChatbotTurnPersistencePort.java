package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.entity.ChatbotTurn.Status;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/** Aggregate persistence boundary; transaction and lock policy remain caller-owned. */
public interface ChatbotTurnPersistencePort {
    Optional<ChatbotTurn> findById(Long id);
    Optional<ChatbotTurn> findByIdForUpdate(Long id);
    Optional<ChatbotTurn> findLatestInteractive(Long conversationId, Long ownerId);
    Optional<ChatbotTurn> findByConversationIdAndIdempotencyKey(Long conversationId,String idempotencyKey);
    Page<ChatbotTurn> findAllByConversationIdOrderByCreatedAtDesc(Long conversationId,Pageable pageable);
    boolean existsByConversationIdAndStatusIn(Long conversationId,Iterable<Status> statuses);
    void lockAdmission(long tenantId, long ownerId);
    long countByOwnerIdAndCreatedAtAfter(Long ownerId,Instant createdAt);
    long countByOwnerIdAndStatusIn(Long ownerId,Iterable<Status> statuses);
    ChatbotTurn saveAndFlush(ChatbotTurn turn);
}
