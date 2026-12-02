package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.AcademyAssistantOutbox;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

/** Aggregate persistence boundary; transaction and lock policy remain caller-owned. */
public interface AcademyAssistantOutboxPersistencePort {
    List<AcademyAssistantOutbox> findTop50ByPublishedAtIsNullAndAvailableAtBeforeOrderByIdAsc(Instant now);
    Optional<AcademyAssistantOutbox> findByEventIdAndTurnId(UUID eventId,Long turnId);
    Optional<AcademyAssistantOutbox> findById(Long id);
    AcademyAssistantOutbox save(AcademyAssistantOutbox event);
}
