package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery.ReportGenerationPreview;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CompletionKind;
import com.lumie.ai.application.dto.response.SemanticExecution.ReportTarget;
import com.lumie.ai.application.port.out.AcademyAssistantConversationPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantTurnPersistencePort;
import com.lumie.ai.application.service.AcademyAssistantTurnService.TurnResponse;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.api.ExamReportRequestService;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AcademyAssistantReportConfirmation {
    private static final Duration CONFIRMATION_WINDOW = Duration.ofMinutes(10);
    private static final String RECEIPT = "report_job_accepted";
    private static final Pattern APPROVE = Pattern.compile(
            "(?:(?:확인했어요[, ]+)?(?:생성\\s*)?승인(?:합니다)?)[.!]?");
    private static final Pattern RECOVER = Pattern.compile(
            "(?:응답이\\s*끊겼어|답이\\s*끊겼는데)[, ]+"
                    + "(?:성적표\\s*)?(?:다시\\s*만들어\\s*줘|다시\\s*생성해\\s*주세요)[.!]?");

    private final AcademyAssistantConversationPersistencePort conversations;
    private final AcademyAssistantTurnPersistencePort turns;
    private final SemanticAuthorizationService authorization;
    private final SemanticStateStore states;
    private final SemanticEvidenceStore evidence;
    private final AcademyAssistantReportTargets targets;
    private final ExamReportRequestService requests;
    private final ExamAssistantService exams;
    private final ObjectMapper mapper;

    @Transactional
    public Optional<TurnResponse> handle(Long conversationId, String idempotencyKey, String rawMessage) {
        if (rawMessage == null) return Optional.empty();
        String message = rawMessage.strip();
        boolean approving = APPROVE.matcher(message).matches();
        if (!approving && !RECOVER.matcher(message).matches()) return Optional.empty();
        long ownerId = UserContextHolder.getRequiredUserId();
        var principal = authorization.currentPrincipal(ownerId);
        var sessionRole = UserContextHolder.getUserRole();
        if (!("OWNER".equals(principal.role()) || "MANAGER".equals(principal.role()))
                || sessionRole == null || !principal.role().equals(sessionRole.name())) return Optional.empty();

        var conversation = conversations.findByIdAndOwnerIdForUpdate(conversationId, ownerId)
                .orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_NOT_FOUND));
        Instant now = Instant.now();
        if (!conversation.getExpiresAt().isAfter(now)) throw new AiException(AiErrorCode.CONVERSATION_NOT_FOUND);
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID);
        }
        String fingerprint = AcademyAssistantTurnService.fingerprint("report_job\u0000" + message);
        var existing = turns.findByConversationIdAndIdempotencyKey(conversationId, idempotencyKey);
        if (existing.isPresent()) {
            var turn = existing.orElseThrow();
            if (!isReceipt(turn)) return Optional.empty();
            if (!turn.getRequestFingerprint().equals(fingerprint)) throw stalePreview();
            return Optional.of(response(turn, true));
        }

        var latest = turns.findLatestInteractive(conversationId, ownerId).orElse(null);
        if (latest != null && isReceipt(latest)) {
            long jobId = latest.getResponseJson().path("jobId").asLong();
            long examId = latest.getResponseJson().path("examId").asLong();
            var job = exams.reportArchive(jobId).filter(item -> item.examId() == examId)
                    .orElseThrow(AcademyAssistantReportConfirmation::stalePreview);
            return Optional.of(receipt(conversation, ownerId, idempotencyKey, fingerprint, message,
                    now, examId, jobId, true, job.availableAt(now)));
        }
        if (!approving) return Optional.empty();

        var loaded = states.load(conversation);
        var state = loaded.state();
        if (state.activeTask().size() != 1
                || !(state.activeTask().getFirst() instanceof ReportGenerationPreview query)) return Optional.empty();
        var stableTarget = requirePreview(query, loaded, principal, latest, now);
        var fresh = targets.resolve(query.examName());
        if (!stableTarget.equals(fresh.evidence().target())) throw stalePreview();
        long jobId = requests.queueReport(stableTarget.examId(), fresh.studentIds());
        long version = state.contextVersion();
        states.write(conversation, version, SemanticConversationState.empty(version));
        return Optional.of(receipt(conversation, ownerId, idempotencyKey, fingerprint, message, now,
                stableTarget.examId(), jobId, false, false));
    }

    private ReportTarget requirePreview(ReportGenerationPreview query, SemanticStateStore.Loaded loaded,
            AccessScope principal, AcademyAssistantTurn latest, Instant now) {
        var state = loaded.state();
        if (loaded.status() != SemanticStateStore.LoadStatus.READY || state.phase() != Phase.COMPLETED
                || state.scopeMention() == Scope.OTHER || query.examName() == null
                || state.plans().size() != 1 || !state.plans().equals(state.lastSuccessfulPlan())
                || latest == null || !"COMPLETED".equals(latest.getStatus()) || latest.getFinishedAt() == null
                || latest.getFinishedAt().isAfter(now)
                || !latest.getFinishedAt().isAfter(now.minus(CONFIRMATION_WINDOW))) throw stalePreview();
        var plan = state.plans().getFirst();
        if (!plan.query().equals(query) || !plan.authorization().equals(principal.stamp())) throw stalePreview();
        var output = evidence.loadOutput(latest).orElseThrow(AcademyAssistantReportConfirmation::stalePreview);
        if (output.completionKind() != CompletionKind.READ || output.scopes().size() != 1
                || !output.notices().isEmpty()) throw stalePreview();
        var section = output.scopes().getFirst();
        var approval = section.reportPreviewApproval();
        if (!(section.query() instanceof ReportGenerationPreview) || !section.complete()
                || !section.references().isEmpty() || !section.population().equals(plan.population())
                || approval == null || !plan.id().equals(approval.planId())
                || !section.authorization().stamp().equals(principal.stamp())) throw stalePreview();
        return approval.target();
    }

    private TurnResponse receipt(AcademyAssistantConversation conversation, long ownerId,
            String key, String fingerprint, String message, Instant now, long examId, long jobId,
            boolean reused, boolean ready) {
        conversation.renewExpiration(now.plus(30, ChronoUnit.DAYS));
        var body = mapper.createObjectNode().put("templateCode", RECEIPT)
                .put("examId", examId).put("jobId", jobId).put("reused", reused);
        String text = (reused ? "이미 등록된 성적표 생성 작업을 확인했습니다." : "성적표 생성 작업을 등록했습니다.")
                + " 작업 번호는 RJ" + jobId + "입니다.";
        if (ready) text += " 다운로드: /api/v1/exams/" + examId + "/reports/jobs/" + jobId + "/download";
        body.put("text", text);
        var turn = new AcademyAssistantTurn(conversation, ownerId, key, fingerprint, message, null, now);
        turn.complete(body, now);
        return response(turns.saveAndFlush(turn), false);
    }

    static boolean isReceipt(AcademyAssistantTurn turn) {
        var body = turn.getResponseJson();
        return "COMPLETED".equals(turn.getStatus()) && body != null
                && RECEIPT.equals(body.path("templateCode").asText());
    }

    private static TurnResponse response(AcademyAssistantTurn turn, boolean duplicate) {
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(),
                turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), duplicate, turn.getResponseJson());
    }

    private static AiException stalePreview() {
        return new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT,
                "유효한 성적표 생성 미리보기가 없습니다. 시험과 생성 대상을 다시 확인해 주세요.");
    }
}
