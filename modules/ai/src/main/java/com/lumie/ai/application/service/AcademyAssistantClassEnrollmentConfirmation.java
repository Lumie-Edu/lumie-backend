package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassEnrollmentPreview;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CompletionKind;
import com.lumie.ai.application.dto.response.SemanticExecution.EnrollmentTarget;
import com.lumie.ai.application.port.out.AcademyAssistantConversationPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantTurnPersistencePort;
import com.lumie.ai.application.service.AcademyAssistantTurnService.TurnResponse;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.vo.ClassEnrollmentConfirmationCommand;
import com.lumie.classroom.api.ClassEnrollmentApprovalService;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.student.api.StudentService;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AcademyAssistantClassEnrollmentConfirmation {
    private static final Duration CONFIRMATION_WINDOW = Duration.ofMinutes(10);

    private final AcademyAssistantConversationPersistencePort conversations;
    private final AcademyAssistantTurnPersistencePort turns;
    private final SemanticAuthorizationService authorization;
    private final SemanticStateStore states;
    private final SemanticEvidenceStore evidence;
    private final ClassEnrollmentTargets targets;
    private final StudentService students;
    private final ClassEnrollmentApprovalService classes;
    private final ObjectMapper mapper;

    @Transactional
    public TurnResponse confirm(Long conversationId, String idempotencyKey, ClassEnrollmentConfirmationCommand command) {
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
        String fingerprint = AcademyAssistantTurnService.fingerprint("class_enrollment_confirmation\u0000" + message);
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
        var target = preview.target();
        if (!target.equals(targets.resolve(preview.query()).target())
                || !students.lockActiveStudentAccountLink(target.studentId(), target.accountId())
                || !classes.enrollConfirmed(target.classroom(), target.studentId())) {
            throw stalePreview();
        }

        long version = loaded.state().contextVersion();
        states.write(conversation, version, SemanticConversationState.empty(version));
        conversation.renewExpiration(now.plus(30, ChronoUnit.DAYS));
        var body = mapper.createObjectNode().put("templateCode", "class_enrollment_confirmed")
                .put("text", preview.query().studentName() + " 학생을 " + target.classroom().name()
                        + "에 수강 등록했습니다.");
        var turn = new AcademyAssistantTurn(conversation, ownerId, idempotencyKey, fingerprint, message, null, now);
        turn.complete(body, now);
        return response(turns.saveAndFlush(turn), false);
    }

    private record Preview(ClassEnrollmentPreview query, EnrollmentTarget target) {}

    private Preview requireCurrentPreview(AcademyAssistantConversation conversation,
            ClassEnrollmentConfirmationCommand command, SemanticStateStore.Loaded loaded, AccessScope principal, Instant now) {
        var state = loaded.state();
        if (loaded.status() != SemanticStateStore.LoadStatus.READY || state.phase() != Phase.COMPLETED
                || state.taskId() == null || state.scopeMention() == Scope.OTHER
                || state.activeTask().size() != 1
                || !(state.activeTask().getFirst() instanceof ClassEnrollmentPreview preview)
                || preview.studentName() == null || preview.className() == null || state.plans().size() != 1 || !state.plans().equals(state.lastSuccessfulPlan())) {
            throw stalePreview();
        }
        var plan = state.plans().getFirst();
        if (!plan.query().equals(preview) || !plan.authorization().equals(principal.stamp())) throw stalePreview();
        var previous = turns.findLatestInteractive(conversation.getId(), conversation.getOwnerId())
                .orElseThrow(AcademyAssistantClassEnrollmentConfirmation::stalePreview);
        if (!"COMPLETED".equals(previous.getStatus()) || previous.getFinishedAt() == null
                || previous.getFinishedAt().isAfter(now)
                || !previous.getFinishedAt().isAfter(now.minus(CONFIRMATION_WINDOW))) throw stalePreview();
        var output = evidence.loadOutput(previous).orElseThrow(AcademyAssistantClassEnrollmentConfirmation::stalePreview);
        if (output.completionKind() != CompletionKind.READ || output.scopes().size() != 1 || !output.notices().isEmpty()) {
            throw stalePreview();
        }
        var section = output.scopes().getFirst();
        if (!(section.query() instanceof ClassEnrollmentPreview) || !section.population().equals(plan.population())
                || !section.complete() || !section.references().isEmpty() || section.classEnrollmentApproval() == null
                || !command.previewId().equals(section.classEnrollmentApproval().previewId())
                || !plan.id().equals(section.classEnrollmentApproval().planId())
                || !section.authorization().stamp().equals(principal.stamp())) throw stalePreview();
        return new Preview(preview, section.classEnrollmentApproval().target());
    }

    private static TurnResponse response(AcademyAssistantTurn turn, boolean duplicate) {
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(),
                turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), duplicate, turn.getResponseJson());
    }

    private static AiException stalePreview() {
        return new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "유효한 수강 등록 확인 요청이 없습니다. 학생과 수업을 다시 확인해 주세요.");
    }
}
