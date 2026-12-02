package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.ChatbotConversation;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/** Aggregate persistence boundary; transaction and lock policy remain caller-owned. */
public interface ChatbotConversationPersistencePort {
    Optional<ChatbotConversation> findByIdAndOwnerId(Long id,Long ownerId);
    Optional<ChatbotConversation> findByIdAndOwnerIdForUpdate(Long id,Long ownerId);
    Optional<ChatbotConversation> findByOwnerIdAndCreationKey(Long ownerId,String creationKey);
    Page<ChatbotConversation> findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(Long ownerId,Instant now,Pageable pageable);
    ChatbotConversation saveAndFlush(ChatbotConversation conversation);
    void delete(ChatbotConversation conversation);
}
