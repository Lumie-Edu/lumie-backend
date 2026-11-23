package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.persistence.AcademyAssistantOutboxJpaRepository;
import com.lumie.ai.adapter.out.persistence.AcademyAssistantTurnJpaRepository;
import com.lumie.ai.domain.entity.AcademyAssistantOutbox;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.messaging.academyassistant.AcademyAssistantTurnRequestedV1;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AcademyAssistantOutboxService {

    private final AcademyAssistantOutboxJpaRepository repository;
    private final AcademyAssistantTurnJpaRepository turns;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public List<OutboxEvent> pending() {
        return repository.findTop50ByPublishedAtIsNullAndAvailableAtBeforeOrderByIdAsc(Instant.now())
                .stream()
                .map(event -> new OutboxEvent(event.getId(), event.getEventId().toString(), event.getPayload().toString()))
                .toList();
    }

    @Transactional
    public void markPublished(Long id) {
        repository.findById(id).ifPresent(event -> event.markPublished(Instant.now()));
    }

    @Transactional
    public int recoverExpiredLeases(Instant now) {
        var expired = new java.util.ArrayList<>(
                turns.findTop50ByStatusAndLeaseUntilBeforeOrderByLeaseUntilAsc("PROCESSING", now));
        expired.addAll(turns.findTop50ByStatusAndDeadlineAtBeforeOrderByDeadlineAtAsc("PENDING", now));
        for (AcademyAssistantTurn turn : expired.stream().distinct().toList()) {
            if (turn.isPastDeadline(now) || turn.getGeneration() >= 2) {
                turn.failPermanently(now);
                continue;
            }
            turn.scheduleRetry(now.plusSeconds(30));
            UUID eventId = UUID.randomUUID();
            var payload = new AcademyAssistantTurnRequestedV1(
                    1, eventId.toString(), TenantContextHolder.getRequiredTenant(), turn.getId().toString(),
                    turn.getGeneration(), UUID.randomUUID().toString());
            repository.save(new AcademyAssistantOutbox(turn, turn.getGeneration(), eventId,
                    objectMapper.valueToTree(payload)));
        }
        return expired.size();
    }

    public record OutboxEvent(Long id, String eventId, String payload) {}
}
