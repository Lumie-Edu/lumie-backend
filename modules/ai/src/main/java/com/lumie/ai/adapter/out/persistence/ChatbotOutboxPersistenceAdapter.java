package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.application.port.out.ChatbotOutboxPersistencePort;
import com.lumie.ai.domain.entity.ChatbotOutbox;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ChatbotOutboxPersistenceAdapter implements ChatbotOutboxPersistencePort {
    private final ChatbotOutboxJpaRepository repository;
    @Override public List<ChatbotOutbox> findTop50ByPublishedAtIsNullAndAvailableAtBeforeOrderByIdAsc(Instant now) { return repository.findTop50ByPublishedAtIsNullAndAvailableAtBeforeOrderByIdAsc(now); }
    @Override public Optional<ChatbotOutbox> findByEventIdAndTurnId(UUID eventId,Long turnId) { return repository.findByEventIdAndTurnId(eventId,turnId); }
    @Override public Optional<ChatbotOutbox> findById(Long id) { return repository.findById(id); }
    @Override public ChatbotOutbox save(ChatbotOutbox event) { return repository.save(event); }
}
