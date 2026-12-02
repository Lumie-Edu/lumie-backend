package com.lumie.ai.application.service;

import com.lumie.ai.application.port.out.AcademyAssistantOutboxPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantTurnMaintenancePort;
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
import org.springframework.transaction.annotation.Propagation;

@Service
@RequiredArgsConstructor
public class AcademyAssistantOutboxService {

    private final AcademyAssistantOutboxPersistencePort repository;
    private final AcademyAssistantTurnMaintenancePort maintenance;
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

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int recoverExpiredLeases(Instant now) {
        int recovered=0;
        for (var candidate:maintenance.expiredAttempts(now,100)) {
            var conversation=maintenance.lockConversation(candidate.conversationId(),candidate.ownerId());
            if (conversation.isEmpty()) continue;
            if (!candidate.conversationId().equals(conversation.get().getId())
                    || !candidate.ownerId().equals(conversation.get().getOwnerId())) continue;
            var locked=maintenance.lockTurn(candidate.id());
            if (locked.isEmpty()) continue;
            var turn=locked.get();
            if (!candidate.id().equals(turn.getId()) || !candidate.conversationId().equals(turn.getConversation().getId())
                    || !candidate.ownerId().equals(turn.getConversation().getOwnerId())
                    || !turn.getOwnerId().equals(candidate.ownerId()) || !expired(turn,now)) continue;
            recovered++;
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
        return recovered;
    }
    private boolean expired(AcademyAssistantTurn turn,Instant now) {
        return ("PENDING".equals(turn.getStatus()) && turn.isPastDeadline(now))
                || ("PROCESSING".equals(turn.getStatus()) && (turn.isPastDeadline(now)
                    || (turn.getLeaseUntil()!=null && !turn.getLeaseUntil().isAfter(now))));
    }

    public record OutboxEvent(Long id, String eventId, String payload) {}
}
