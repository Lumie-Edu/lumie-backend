package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/** Aggregate persistence boundary; transaction and lock policy remain caller-owned. */
public interface AcademyAssistantConversationPersistencePort {
    Optional<AcademyAssistantConversation> findByIdAndOwnerId(Long id,Long ownerId);
    Optional<AcademyAssistantConversation> findByIdAndOwnerIdForUpdate(Long id,Long ownerId);
    Optional<AcademyAssistantConversation> findByOwnerIdAndCreationKey(Long ownerId,String creationKey);
    Page<AcademyAssistantConversation> findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(Long ownerId,Instant now,Pageable pageable);
    AcademyAssistantConversation saveAndFlush(AcademyAssistantConversation conversation);
    void delete(AcademyAssistantConversation conversation);
}
