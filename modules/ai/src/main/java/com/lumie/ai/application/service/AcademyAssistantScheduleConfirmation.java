package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CompletionKind;
import com.lumie.ai.application.port.out.AcademyAssistantConversationPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantTurnPersistencePort;
import com.lumie.ai.application.service.AcademyAssistantTurnService.TurnResponse;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.ai.domain.entity.AcademyAssistantTurn.Origin;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.vo.ScheduleConfirmationCommand;
import com.lumie.ai.domain.vo.WeeklyAssistantReminder;
import com.lumie.common.tenant.UserContextHolder;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AcademyAssistantScheduleConfirmation {
    private static final Duration CONFIRMATION_WINDOW = Duration.ofMinutes(10);
    private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
            .withZone(ZoneId.of(WeeklyAssistantReminder.ZONE_ID));

    private final AcademyAssistantConversationPersistencePort conversations;
    private final AcademyAssistantTurnPersistencePort turns;
    private final AcademyAssistantScheduleService schedules;
    private final SemanticAuthorizationService authorization;
    private final SemanticStateStore states;
    private final SemanticEvidenceStore evidence;
    private final ObjectMapper mapper;

    @Transactional
    public TurnResponse confirm(Long conversationId, String idempotencyKey, ScheduleConfirmationCommand command) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID, "유효한 Idempotency-Key가 필요합니다.");
        }
        Long ownerId = UserContextHolder.getRequiredUserId();
        var principal = authorization.currentPrincipal(ownerId);
        var conversation = conversations.findByIdAndOwnerIdForUpdate(conversationId, ownerId)
                .orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_NOT_FOUND));
        Instant now = Instant.now();
        if (!conversation.getExpiresAt().isAfter(now)) throw new AiException(AiErrorCode.CONVERSATION_NOT_FOUND);

        String message = command.message();
        String fingerprint = AcademyAssistantTurnService.fingerprint(message + "\u0000");
        var existing = turns.findByConversationIdAndIdempotencyKey(conversationId, idempotencyKey);
        if (existing.isPresent()) {
            var turn = existing.orElseThrow();
            if (!turn.getRequestFingerprint().equals(fingerprint) || turn.getOrigin() != Origin.SCHEDULE_CONFIRMATION) {
                throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "이 요청 키는 다른 요청에 이미 사용되었습니다.");
            }
            return response(turn,true);
        }

        var loaded = states.load(conversation);
        var preview = requireCurrentPreview(conversation, command, loaded, principal, now);
        var reminder = new WeeklyAssistantReminder(preview.dayOfWeek(), preview.hour(), preview.minute(), preview.text());
        var registration = schedules.create(conversationId, UUID.randomUUID().toString(), reminder).schedule();

        // Consume the preview, register its schedule, and store the visible receipt as one transaction.
        long version = loaded.state().contextVersion();
        states.write(conversation,version,SemanticConversationState.empty(version));
        conversation.renewExpiration(now.plus(30, ChronoUnit.DAYS));
        var body = mapper.createObjectNode().put("templateCode","schedule_registered")
                .put("text","주간 알림을 등록했습니다. 다음 알림은 "
                        + LOCAL_TIME.format(registration.nextRunAt()) + " (한국 시간)에 이 대화에 표시됩니다.");
        var turn = new AcademyAssistantTurn(conversation,ownerId,idempotencyKey,fingerprint,message,null,now);
        turn.completeScheduleOutput(Origin.SCHEDULE_CONFIRMATION,body,now);
        return response(turns.saveAndFlush(turn),false);
    }

    private SemanticQuery.SchedulePreview requireCurrentPreview(
            AcademyAssistantConversation conversation, ScheduleConfirmationCommand command,
            SemanticStateStore.Loaded loaded, AccessScope principal, Instant now) {
        var state = loaded.state();
        if (loaded.status() != SemanticStateStore.LoadStatus.READY || state.phase() != Phase.COMPLETED
                || !command.previewId().equals(state.taskId()) || state.scopeMention() == Scope.OTHER
                || state.activeTask().size() != 1
                || !(state.activeTask().getFirst() instanceof SemanticQuery.SchedulePreview preview)
                || preview.text() == null || state.plans().size() != 1 || !state.plans().equals(state.lastSuccessfulPlan())) {
            throw stalePreview();
        }
        var plan = state.plans().getFirst();
        if (!plan.query().equals(preview) || !plan.authorization().equals(principal.stamp())) throw stalePreview();

        var previous = turns.findLatestInteractive(conversation.getId(),conversation.getOwnerId())
                .orElseThrow(AcademyAssistantScheduleConfirmation::stalePreview);
        if (!"COMPLETED".equals(previous.getStatus()) || previous.getFinishedAt() == null
                || previous.getFinishedAt().isAfter(now)
                || !previous.getFinishedAt().isAfter(now.minus(CONFIRMATION_WINDOW))) throw stalePreview();

        var output = evidence.loadOutput(previous).orElseThrow(AcademyAssistantScheduleConfirmation::stalePreview);
        if (output.completionKind() != CompletionKind.READ || output.scopes().size() != 1 || !output.notices().isEmpty()) {
            throw stalePreview();
        }
        var section = output.scopes().getFirst();
        if (!(section.query() instanceof SemanticQuery.SchedulePreview) || !section.population().equals(plan.population())
                || !section.complete() || !section.references().isEmpty()
                || !section.authorization().stamp().equals(principal.stamp())) throw stalePreview();
        return preview;
    }

    private static TurnResponse response(AcademyAssistantTurn turn, boolean duplicate) {
        return new TurnResponse(turn.getId(),turn.getUserMessageId(),turn.getAssistantMessageId(),turn.getRequestText(),
                turn.getCreatedAt(),turn.getStatus(),turn.getGeneration(),duplicate,turn.getResponseJson());
    }

    private static AiException stalePreview() {
        return new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "활성 예약 미리보기가 없습니다. 예약을 다시 요청해 주세요.");
    }
}
