package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.domain.entity.AcademyAssistantOutbox;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AcademyAssistantOutboxJpaRepository extends JpaRepository<AcademyAssistantOutbox, Long> {

    List<AcademyAssistantOutbox> findTop50ByPublishedAtIsNullAndAvailableAtBeforeOrderByIdAsc(Instant now);

    Optional<AcademyAssistantOutbox> findByEventIdAndTurnId(UUID eventId, Long turnId);
}
