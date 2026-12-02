package com.lumie.ai.application.service;

import com.lumie.ai.domain.entity.ChatbotTurn.Status;
import com.lumie.ai.application.port.out.ChatbotRetentionPort;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

@Service
@RequiredArgsConstructor
public class ChatbotRetentionService {

    private final ChatbotRetentionPort persistence;
    private final SemanticEvidenceStore documents;
    public record SweepResult(int deleted,int compacted,int discarded,boolean more) {}

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public SweepResult sweepBatch(Instant now,int limit) {
        TenantContextHolder.getRequiredTenantId();
        if (limit<1 || limit>100) throw new IllegalArgumentException("Retention batch must be between 1 and 100");
        int deleted=0,compacted=0,discarded=0,work=0;
        var candidates=persistence.candidates(now,limit);
        boolean more=candidates.size()>=limit;
        for (var id:candidates) {
            if (work>=limit) { more=true;break; }
            var locked=persistence.lockConversation(id);
            if (locked.isEmpty()) continue;
            var conversation=locked.get();
            if (!id.equals(conversation.getId())) continue;
            if (!conversation.getExpiresAt().isAfter(now)) {
                persistence.deleteConversation(conversation);deleted++;work++;continue;
            }
            int remaining=limit-work;
            var turnIds=persistence.obsoleteTurns(id,now,remaining);
            if (turnIds.size()>=remaining) more=true;
            for (var turnId:turnIds) {
                if (work>=limit) { more=true;break; }
                var lockedTurn=persistence.lockTurn(turnId);
                if (lockedTurn.isEmpty()) continue;
                var turn=lockedTurn.get();
                if (!turnId.equals(turn.getId()) || !id.equals(turn.getConversation().getId())
                        || !conversation.getOwnerId().equals(turn.getOwnerId())
                        || !conversation.getOwnerId().equals(turn.getConversation().getOwnerId())) continue;
                if (turn.getEvidenceJson()==null && turn.getAttemptToken()==null) continue;
                if (turn.status() == Status.COMPLETED && turn.getEvidenceJson()!=null
                        && turn.getEvidenceJson().path("semanticVersion").asInt()==2
                        && (!"output_authorization".equals(turn.getEvidenceJson().path("documentType").asText()) || turn.getAttemptToken()!=null)) {
                    try { documents.compactCompleted(turn);compacted++; }
                    catch (AiException invalidProof) { turn.discardAttemptPayload();discarded++; }
                    work++;
                } else if (turn.status() == Status.COMPLETED && turn.getAttemptToken()!=null) {
                    turn.discardCompletedToken();discarded++;work++;
                } else if (turn.status() == Status.FAILED) {
                    turn.discardAttemptPayload();discarded++;work++;
                } else if ((turn.status() == Status.PENDING || turn.status() == Status.PROCESSING) && turn.isPastDeadline(now)) {
                    turn.failPermanently(now);discarded++;work++;
                }
            }
        }
        return new SweepResult(deleted,compacted,discarded,more);
    }
}
