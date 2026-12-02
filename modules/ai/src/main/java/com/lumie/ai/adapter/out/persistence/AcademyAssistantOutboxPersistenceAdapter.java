package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.application.port.out.AcademyAssistantOutboxPersistencePort;
import com.lumie.ai.domain.entity.AcademyAssistantOutbox;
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
public class AcademyAssistantOutboxPersistenceAdapter implements AcademyAssistantOutboxPersistencePort {
    private final AcademyAssistantOutboxJpaRepository repository;
    @Override public List<AcademyAssistantOutbox> findTop50ByPublishedAtIsNullAndAvailableAtBeforeOrderByIdAsc(Instant now) { return repository.findTop50ByPublishedAtIsNullAndAvailableAtBeforeOrderByIdAsc(now); }
    @Override public Optional<AcademyAssistantOutbox> findByEventIdAndTurnId(UUID eventId,Long turnId) { return repository.findByEventIdAndTurnId(eventId,turnId); }
    @Override public Optional<AcademyAssistantOutbox> findById(Long id) { return repository.findById(id); }
    @Override public AcademyAssistantOutbox save(AcademyAssistantOutbox event) { return repository.save(event); }
}
