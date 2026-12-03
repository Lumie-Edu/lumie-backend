package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.ChatbotConversation;
import java.time.Instant;
import java.util.Optional;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

/** Aggregate persistence boundary; transaction and lock policy remain caller-owned. */
public interface ChatbotConversationPersistencePort {
    Optional<ChatbotConversation> findByIdAndOwnerId(Long id,Long ownerId);
    Optional<ChatbotConversation> findByIdAndOwnerIdForUpdate(Long id,Long ownerId);
    Optional<ChatbotConversation> findByOwnerIdAndCreationKey(Long ownerId,String creationKey);
    PageResult<ChatbotConversation> findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(Long ownerId,Instant now,PageQuery pageable);
    ChatbotConversation saveAndFlush(ChatbotConversation conversation);
    void delete(ChatbotConversation conversation);
}
