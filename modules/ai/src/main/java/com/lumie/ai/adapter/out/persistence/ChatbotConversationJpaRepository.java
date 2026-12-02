package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.domain.entity.ChatbotConversation;
import java.util.Optional;
import java.time.Instant;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ChatbotConversationJpaRepository
        extends JpaRepository<ChatbotConversation, Long> {
    @Query(value="SELECT c.id FROM chatbot_conversations c WHERE c.expires_at <= :now "
            + "OR EXISTS (SELECT 1 FROM chatbot_turns t WHERE t.conversation_id = c.id AND "
            + ChatbotTurnJpaRepository.RETENTION_ELIGIBLE + ") ORDER BY c.id LIMIT :limit",nativeQuery=true)
    java.util.List<Long> findRetentionIds(@Param("now") Instant now,@Param("limit") int limit);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select conversation from ChatbotConversation conversation where conversation.id = :id")
    Optional<ChatbotConversation> lockForMaintenance(@Param("id") Long id);

    Optional<ChatbotConversation> findByIdAndOwnerId(Long id, Long ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select conversation from ChatbotConversation conversation "
            + "where conversation.id = :id and conversation.ownerId = :ownerId")
    Optional<ChatbotConversation> findByIdAndOwnerIdForUpdate(
            @Param("id") Long id, @Param("ownerId") Long ownerId);

    Optional<ChatbotConversation> findByOwnerIdAndCreationKey(Long ownerId, String creationKey);

    long deleteByExpiresAtBefore(Instant expiresAt);

    Page<ChatbotConversation> findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(
            Long ownerId, Instant now, Pageable pageable);
}
