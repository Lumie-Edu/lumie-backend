package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery.StaffTerminationPreview;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CompletionKind;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffTerminationTarget;
import com.lumie.ai.application.port.out.AcademyAssistantConversationPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantTurnPersistencePort;
import com.lumie.ai.application.service.AcademyAssistantTurnService.TurnResponse;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.vo.StaffTerminationConfirmationCommand;
import com.lumie.auth.api.AuthService;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.staff.api.StaffTerminationService;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AcademyAssistantStaffTerminationConfirmation {
    private static final Duration CONFIRMATION_WINDOW = Duration.ofMinutes(10);

    private final AcademyAssistantConversationPersistencePort conversations;
    private final AcademyAssistantTurnPersistencePort turns;
    private final SemanticAuthorizationService authorization;
    private final SemanticStateStore states;
    private final SemanticEvidenceStore evidence;
    private final AuthService accounts;
    private final StaffTerminationService staff;
    private final ObjectMapper mapper;

    @Transactional
    public TurnResponse confirm(Long conversationId, String idempotencyKey, StaffTerminationConfirmationCommand command) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID, "유효한 Idempotency-Key가 필요합니다.");
        }
        Long ownerId = UserContextHolder.getRequiredUserId();
        var principal = authorization.currentPrincipal(ownerId);
        var sessionRole = UserContextHolder.getUserRole();
        if (!("OWNER".equals(principal.role()) || "MANAGER".equals(principal.role()))
                || sessionRole == null || !principal.role().equals(sessionRole.name())) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var conversation = conversations.findByIdAndOwnerIdForUpdate(conversationId, ownerId)
                .orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_NOT_FOUND));
        Instant now = Instant.now();
        if (!conversation.getExpiresAt().isAfter(now)) throw new AiException(AiErrorCode.CONVERSATION_NOT_FOUND);

        String message = command.message();
        String fingerprint = AcademyAssistantTurnService.fingerprint("staff_termination_confirmation\u0000" + message);
        var existing = turns.findByConversationIdAndIdempotencyKey(conversationId, idempotencyKey);
        if (existing.isPresent()) {
            var turn = existing.orElseThrow();
            if (!turn.getRequestFingerprint().equals(fingerprint)) {
                throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "이 요청 키는 다른 요청에 이미 사용되었습니다.");
            }
            return response(turn, true);
        }

        var loaded = states.load(conversation);
        var preview = requireCurrentPreview(conversation, command, loaded, principal, now);
        var matches = accounts.findAccountIdsByDisplayName(preview.name(), 2);
        var target = preview.target();
        if (matches.size() != 1 || matches.getFirst() != target.accountId()
                || !staff.terminateConfirmed(target.staffId(), target.accountId(), target.staffVersion())) {
            throw stalePreview();
        }

        long version = loaded.state().contextVersion();
        states.write(conversation, version, SemanticConversationState.empty(version));
        conversation.renewExpiration(now.plus(30, ChronoUnit.DAYS));
        var body = mapper.createObjectNode().put("templateCode", "staff_terminated")
                .put("text", "승인한 직원의 퇴사 처리를 완료했습니다. 해당 직원은 비활성 상태입니다.");
        var turn = new AcademyAssistantTurn(conversation, ownerId, idempotencyKey, fingerprint, message, null, now);
        turn.complete(body, now);
        return response(turns.saveAndFlush(turn), false);
    }

    private record Preview(String name, StaffTerminationTarget target) {}

    private Preview requireCurrentPreview(AcademyAssistantConversation conversation,
            StaffTerminationConfirmationCommand command, SemanticStateStore.Loaded loaded, AccessScope principal, Instant now) {
        var state = loaded.state();
        if (loaded.status() != SemanticStateStore.LoadStatus.READY || state.phase() != Phase.COMPLETED
                || state.taskId() == null || state.scopeMention() == Scope.OTHER
                || state.activeTask().size() != 1
                || !(state.activeTask().getFirst() instanceof StaffTerminationPreview preview)
                || preview.staffName() == null || state.plans().size() != 1 || !state.plans().equals(state.lastSuccessfulPlan())) {
            throw stalePreview();
        }
        var plan = state.plans().getFirst();
        if (!plan.query().equals(preview) || !plan.authorization().equals(principal.stamp())) throw stalePreview();
        var previous = turns.findLatestInteractive(conversation.getId(), conversation.getOwnerId())
                .orElseThrow(AcademyAssistantStaffTerminationConfirmation::stalePreview);
        if (!"COMPLETED".equals(previous.getStatus()) || previous.getFinishedAt() == null
                || previous.getFinishedAt().isAfter(now)
                || !previous.getFinishedAt().isAfter(now.minus(CONFIRMATION_WINDOW))) throw stalePreview();
        var output = evidence.loadOutput(previous).orElseThrow(AcademyAssistantStaffTerminationConfirmation::stalePreview);
        if (output.completionKind() != CompletionKind.READ || output.scopes().size() != 1 || !output.notices().isEmpty()) {
            throw stalePreview();
        }
        var section = output.scopes().getFirst();
        if (!(section.query() instanceof StaffTerminationPreview) || !section.population().equals(plan.population())
                || !section.complete() || !section.references().isEmpty() || section.staffTerminationApproval() == null
                || !command.previewId().equals(section.staffTerminationApproval().previewId())
                || !plan.id().equals(section.staffTerminationApproval().planId())
                || !section.authorization().stamp().equals(principal.stamp())) throw stalePreview();
        return new Preview(preview.staffName(), section.staffTerminationApproval().target());
    }

    private static TurnResponse response(AcademyAssistantTurn turn, boolean duplicate) {
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(),
                turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), duplicate, turn.getResponseJson());
    }

    private static AiException stalePreview() {
        return new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "유효한 퇴사 확인 요청이 없습니다. 직원을 다시 확인해 주세요.");
    }
}
