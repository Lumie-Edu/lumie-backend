package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.domain.entity.ChatbotOutbox;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChatbotOutboxJpaRepository extends JpaRepository<ChatbotOutbox, Long> {

    List<ChatbotOutbox> findTop50ByPublishedAtIsNullAndAvailableAtBeforeOrderByIdAsc(Instant now);

    Optional<ChatbotOutbox> findByEventIdAndTurnId(UUID eventId, Long turnId);
}
