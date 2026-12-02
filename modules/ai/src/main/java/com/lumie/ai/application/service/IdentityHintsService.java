package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticTurnRequests.IdentityHints;
import com.lumie.ai.application.dto.response.SemanticExecution.IdentityHint;
import com.lumie.ai.application.dto.response.SemanticExecution.IdentityHintsView;
import com.lumie.ai.application.port.out.IdentityNameLookupPort;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.common.tenant.TenantContextHolder;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Attempt-fenced name evidence only. This boundary never prepares or mutates conversation work. */
@Service
public class IdentityHintsService {
    private final SemanticAttemptFence attempts;
    private final SemanticAuthorizationService authorization;
    private final IdentityNameLookupPort names;
    public IdentityHintsService(SemanticTurnPersistencePort persistence,SemanticAuthorizationService authorization,IdentityNameLookupPort names) {
        this.attempts=new SemanticAttemptFence(persistence);this.authorization=authorization;this.names=names;
    }
    @Transactional
    public IdentityHintsView hints(Long turnId,IdentityHints request) {
        if (request==null || request.generation()==null || request.generation()<1
                || request.attemptToken()==null || request.attemptToken().isBlank()
                || request.contextVersion()==null || request.contextVersion()<0
                || request.lookups()==null || request.lookups().isEmpty() || request.lookups().size()>44
                || request.lookups().stream().anyMatch(lookup -> lookup==null || lookup.kind()==null
                        || lookup.text()==null || lookup.text().isBlank() || lookup.text().length()>200)
                || request.lookups().stream().distinct().count()!=request.lookups().size()) throw invalid();
        var turn=attempts.lock(turnId);
        attempts.requireAttempt(turn,request.generation(),request.attemptToken());
        if (turn.getConversation().getContextVersion()!=request.contextVersion()) throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT);
        // Validate the entire batch before current() can query any role-derived class/student scope.
        if (request.lookups().stream().anyMatch(lookup -> !turn.getRequestText().contains(lookup.text()))) throw invalid();
        var current=authorization.current(turn.getOwnerId());
        if (current==null || !current.complete() || current.tenantId()!=TenantContextHolder.getRequiredTenantId()
                || current.actorId()!=turn.getOwnerId() || current.role()==null
                || !List.of("OWNER","MANAGER","INSTRUCTOR").contains(current.role())) throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        var hints=new ArrayList<IdentityHint>();
        for (var lookup:request.lookups()) {
            var found=names.lookup(lookup.kind(),lookup.text(),current);
            hints.add(new IdentityHint(lookup.kind(),lookup.text(),found.names(),found.complete()));
        }
        return new IdentityHintsView(request.contextVersion(),hints);
    }
    private static AiException invalid() { return new AiException(AiErrorCode.INVALID_TOOL); }
}
