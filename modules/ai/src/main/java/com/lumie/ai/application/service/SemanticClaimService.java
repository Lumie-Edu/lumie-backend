package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticTurnRequests.Claim;
import com.lumie.ai.application.dto.response.SemanticExecution.ClaimView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reuses durable claim/lease behavior while projecting only the v2 model-safe context. */
@Service
@RequiredArgsConstructor
public class SemanticClaimService {
    private final AcademyAssistantTurnService lifecycle;
    private final SemanticExecutionService execution;

    @Transactional
    public ClaimView claim(Long turnId,Claim request) {
        // Establish the conversation-before-turn lock order before the lifecycle locks its turn.
        execution.authorizeClaim(turnId);
        var claim=lifecycle.claim(turnId,request.eventId(),request.generation());
        if (!"claimed".equals(claim.claimStatus())) return new ClaimView(claim.claimStatus(),null,null,null,null);
        var projection=execution.claimProjection(turnId,request.generation(),claim.attemptToken());
        return new ClaimView("claimed",claim.attemptToken(),claim.message(),projection.context(),projection.taskReadDisposition());
    }
}
