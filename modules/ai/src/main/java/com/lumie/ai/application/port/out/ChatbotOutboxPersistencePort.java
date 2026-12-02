package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.ChatbotOutbox;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

/** Aggregate persistence boundary; transaction and lock policy remain caller-owned. */
public interface ChatbotOutboxPersistencePort {
    List<ChatbotOutbox> findTop50ByPublishedAtIsNullAndAvailableAtBeforeOrderByIdAsc(Instant now);
    Optional<ChatbotOutbox> findByEventIdAndTurnId(UUID eventId,Long turnId);
    Optional<ChatbotOutbox> findById(Long id);
    ChatbotOutbox save(ChatbotOutbox event);
}
