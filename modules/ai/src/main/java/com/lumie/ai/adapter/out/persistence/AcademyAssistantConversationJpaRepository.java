package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import java.util.Optional;
import java.time.Instant;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AcademyAssistantConversationJpaRepository
        extends JpaRepository<AcademyAssistantConversation, Long> {

    Optional<AcademyAssistantConversation> findByIdAndOwnerId(Long id, Long ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select conversation from AcademyAssistantConversation conversation "
            + "where conversation.id = :id and conversation.ownerId = :ownerId")
    Optional<AcademyAssistantConversation> findByIdAndOwnerIdForUpdate(
            @Param("id") Long id, @Param("ownerId") Long ownerId);

    Optional<AcademyAssistantConversation> findByOwnerIdAndCreationKey(Long ownerId, String creationKey);

    long deleteByExpiresAtBefore(Instant expiresAt);

    Page<AcademyAssistantConversation> findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(
            Long ownerId, Instant now, Pageable pageable);
}
