package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lumie.ai.application.port.out.ChatbotConversationPersistencePort;
import com.lumie.ai.application.port.out.ChatbotOutboxPersistencePort;
import com.lumie.ai.application.port.out.ChatbotTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotOutbox;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.entity.ChatbotTurn.Status;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.messaging.chatbot.ChatbotTurnRequestedV1;
import com.lumie.staff.api.StaffService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ChatbotTurnService {
    private static final List<Status> ACTIVE_TURN_STATUSES = List.of(Status.PENDING, Status.PROCESSING);
    private static final long TURN_DEADLINE_SECONDS=45;
    private static final long ATTEMPT_LEASE_SECONDS=15;

    private final ChatbotConversationPersistencePort conversations;
    private final ChatbotTurnPersistencePort turns;
    private final ChatbotOutboxPersistencePort outbox;
    private final ObjectMapper objectMapper;
    private final AuthService authService;
    private final StaffService staffService;
    private final SemanticExecutionService semanticExecution;
    private final LegacyChatbotSupport legacy;
    private final SemanticAttemptFence attempts;

    @Transactional
    public ConversationResponse createConversation(String creationKey) {
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        if (creationKey == null || creationKey.isBlank() || creationKey.length() > 128) {
            throw new AiException(AiErrorCode.CHATBOT_REQUEST_INVALID, "유효한 Idempotency-Key가 필요합니다.");
        }
        lockOwnerAdmission(ownerId);
        var existing = conversations.findByOwnerIdAndCreationKey(ownerId, creationKey);
        if (existing.isPresent()) {
            ChatbotConversation conversation = existing.get();
            return new ConversationResponse(conversation.getId(), conversation.getContextVersion());
        }
        ChatbotConversation saved = conversations.saveAndFlush(
                new ChatbotConversation(ownerId, creationKey, Instant.now().plus(30, ChronoUnit.DAYS)));
        return new ConversationResponse(saved.getId(), saved.getContextVersion());
    }

    @Transactional(readOnly = true)
    public ConversationPage listConversations(int page, int size) {
        validatePage(page, size);
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var result = conversations.findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(
                ownerId, Instant.now(), PageRequest.of(page, size, Sort.by("updatedAt").descending()));
        return new ConversationPage(result.getContent().stream()
                .map(item -> new ConversationItem(item.getId(), item.getContextVersion(), item.getUpdatedAt()))
                .toList(), result.getNumber(), result.getSize(), result.hasNext());
    }

    @Transactional(readOnly = true)
    public ConversationResponse getConversation(Long conversationId) {
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var conversation = requireOwnedActiveConversation(conversationId, ownerId);
        return new ConversationResponse(conversation.getId(), conversation.getContextVersion());
    }

    private ChatbotConversation requireOwnedActiveConversation(Long conversationId, Long ownerId) {
        return conversations.findByIdAndOwnerId(conversationId, ownerId)
                .filter(item -> item.getExpiresAt().isAfter(Instant.now()))
                .orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_NOT_FOUND));
    }

    @Transactional
    public void deleteConversation(Long conversationId) {
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        ChatbotConversation conversation = conversations.findByIdAndOwnerId(conversationId, ownerId)
                .orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_NOT_FOUND));
        conversations.delete(conversation);
    }

    @Transactional(readOnly = true)
    public TurnPage listTurns(Long conversationId, int page, int size) {
        validatePage(page, size);
        Long ownerId = UserContextHolder.getRequiredUserId();
        String role = currentStaffRole(ownerId);
        if (role == null) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        requireOwnedActiveConversation(conversationId, ownerId);
        var result = turns.findAllByConversationIdOrderByCreatedAtDesc(
                conversationId, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        var semanticTurns = result.getContent().stream().filter(ChatbotTurnService::isSemanticAnswer).toList();
        var visibleIds = semanticTurns.isEmpty() ? Set.<Long>of()
                : semanticExecution.visibleHistoryTurnIds(semanticTurns, ownerId);
        return new TurnPage(result.getContent().stream()
                .map(turn -> isSemanticAnswer(turn) ? semanticResponse(turn, visibleIds.contains(turn.getId()))
                        : legacyResponse(turn, ownerId, role))
                .toList(), result.getNumber(), result.getSize(), result.hasNext());
    }

    @Transactional
    public TurnResponse createTurn(Long conversationId, String idempotencyKey, String message,
                                   String selectionHandle) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new AiException(AiErrorCode.CHATBOT_REQUEST_INVALID, "유효한 Idempotency-Key가 필요합니다.");
        }
        if (message == null || message.isBlank() || message.length() > 2000) {
            throw new AiException(AiErrorCode.CHATBOT_REQUEST_INVALID, "메시지는 1자 이상 2,000자 이하로 입력해 주세요.");
        }
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        ChatbotConversation conversation = lockConversationForAdmission(conversationId, ownerId);
        String fingerprint = fingerprint(message + "\u0000" + (selectionHandle == null ? "" : selectionHandle));

        var existing = turns.findByConversationIdAndIdempotencyKey(conversationId, idempotencyKey);
        if (existing.isPresent()) {
            ChatbotTurn turn = existing.get();
            if (!turn.getRequestFingerprint().equals(fingerprint)) {
                throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "이 요청 키는 다른 요청에 사용되었습니다.");
            }
            return duplicateTurnResponse(turn, ownerId);
        }
        boolean semanticSelection=selectionHandle!=null && conversation.getContextJson()!=null
                && conversation.getContextJson().has("semanticV2");
        if (selectionHandle != null && !semanticSelection && !legacy.candidateHandleExists(conversation.getContextJson(), selectionHandle)) {
            throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "더 이상 선택할 수 없는 대상입니다. 후보를 다시 조회해 주세요.");
        }
        requireRequestRate(turns, ownerId);
        requireAvailableTurnSlot(ownerId);
        requireIdleConversation(conversationId);

        com.lumie.ai.application.dto.SemanticSelectionReceipt selectionReceipt=null;
        if (selectionHandle!=null) {
            if (semanticSelection) selectionReceipt=semanticExecution.selectCandidate(conversation,ownerId,selectionHandle);
            else legacy.rememberUserSelection(conversation,selectionHandle);
        }
        conversation.renewExpiration(Instant.now().plus(30, ChronoUnit.DAYS));

        ChatbotTurn input = new ChatbotTurn(
                conversation, ownerId, idempotencyKey, fingerprint, message, selectionHandle,
                Instant.now().plusSeconds(TURN_DEADLINE_SECONDS));
        if (selectionReceipt!=null) input.recordSelectionReceipt(SemanticStorageJson.encode(selectionReceipt));
        ChatbotTurn turn = turns.saveAndFlush(input);
        enqueue(turn);
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false, null);
    }

    private void enqueue(ChatbotTurn turn) {
        UUID eventId = UUID.randomUUID();
        var event = new ChatbotTurnRequestedV1(
                1, eventId.toString(), TenantContextHolder.getRequiredTenant(), turn.getId().toString(),
                turn.getGeneration(), UUID.randomUUID().toString());
        outbox.save(new ChatbotOutbox(turn, turn.getGeneration(), eventId, objectMapper.valueToTree(event)));
    }

    @Transactional(readOnly = true)
    public TurnResponse getTurn(Long conversationId, Long turnId) {
        Long ownerId = UserContextHolder.getRequiredUserId();
        return turns.findById(turnId)
                .filter(turn -> turn.getConversation().getId().equals(conversationId))
                .filter(turn -> turn.getOwnerId().equals(ownerId))
                .filter(turn -> turn.getConversation().getExpiresAt().isAfter(Instant.now()))
                .filter(turn -> isCurrentStaff(ownerId))
                .map(turn -> turnResponse(turn, ownerId))
                .orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_NOT_FOUND));
    }

    @Transactional
    public TurnResponse retryTurn(Long conversationId, Long turnId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new AiException(AiErrorCode.CHATBOT_REQUEST_INVALID, "유효한 Idempotency-Key가 필요합니다.");
        }
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        lockConversationForAdmission(conversationId, ownerId);
        ChatbotTurn turn = turns.findByIdForUpdate(turnId)
                .filter(item -> item.getConversation().getId().equals(conversationId))
                .filter(item -> item.getOwnerId().equals(ownerId))
                .orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_NOT_FOUND));
        if (idempotencyKey.equals(turn.getRetryKey())) {
            return duplicateTurnResponse(turn, ownerId);
        }
        if (turn.getRetryKey() != null) {
            throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "이미 재시도한 질문입니다.");
        }
        if (turn.status() != Status.FAILED || turn.getGeneration() >= 3) {
            throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "현재 상태에서는 질문을 재시도할 수 없습니다.");
        }
        requireIdleConversation(conversationId);
        if (turns.findLatestInteractive(conversationId, ownerId)
                .filter(latest -> turnId.equals(latest.getId())).isEmpty()) {
            throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "대화에서 가장 최근 질문만 재시도할 수 있습니다.");
        }
        requireAvailableTurnSlot(ownerId);
        turn.explicitRetry(idempotencyKey, Instant.now().plusSeconds(TURN_DEADLINE_SECONDS));
        enqueue(turn);
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(),
                turn.getGeneration(), false, null);
    }

    private void lockOwnerAdmission(Long ownerId) {
        turns.lockAdmission(TenantContextHolder.getRequiredTenantId(), ownerId);
    }

    private ChatbotConversation lockConversationForAdmission(Long conversationId, Long ownerId) {
        lockOwnerAdmission(ownerId);
        return conversations.findByIdAndOwnerIdForUpdate(conversationId, ownerId)
                .filter(item -> item.getExpiresAt().isAfter(Instant.now()))
                .orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_NOT_FOUND));
    }

    private void requireIdleConversation(Long conversationId) {
        if (turns.existsByConversationIdAndStatusIn(conversationId, ACTIVE_TURN_STATUSES)) {
            throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "이 대화에 처리 중인 질문이 있습니다.");
        }
    }

    static void requireRequestRate(ChatbotTurnPersistencePort turns, Long ownerId) {
        if (turns.countByOwnerIdAndCreatedAtAfter(ownerId, Instant.now().minus(1, ChronoUnit.MINUTES)) >= 6) {
            throw new AiException(AiErrorCode.CHATBOT_REQUEST_LIMIT);
        }
    }

    private void requireAvailableTurnSlot(Long ownerId) {
        if (turns.countByOwnerIdAndStatusIn(ownerId, ACTIVE_TURN_STATUSES) >= 2) {
            throw new AiException(AiErrorCode.CHATBOT_REQUEST_LIMIT);
        }
    }

    @Transactional
    public ClaimResponse claim(Long turnId, UUID eventId, int generation) {
        var attempt = claimAttempt(turnId, eventId, generation);
        if (attempt.turn() == null) return ClaimResponse.of(attempt.status());
        var turn = attempt.turn();
        Map<String, Object> context = legacy.modelContext(turn.getConversation().getContextJson());
        if (turn.getSelectionHandle() != null) context.put("userSelectionHandle", turn.getSelectionHandle());
        return new ClaimResponse("claimed", attempt.token(), turn.getRequestText(), context);
    }

    @Transactional
    public AttemptClaim claimAttempt(Long turnId, UUID eventId, int generation) {
        ChatbotTurn turn = attempts.lock(turnId);
        if (outbox.findByEventIdAndTurnId(eventId, turnId).filter(event -> event.getGeneration() == generation).isEmpty()) {
            return AttemptClaim.unclaimed("stale_generation");
        }
        if (turn.getGeneration() != generation) {
            return AttemptClaim.unclaimed("stale_generation");
        }
        if (turn.status() == Status.COMPLETED || turn.status() == Status.FAILED) {
            return AttemptClaim.unclaimed("completed");
        }
        if (turn.isPastDeadline(Instant.now())) {
            turn.failPermanently(Instant.now());
            return AttemptClaim.unclaimed("expired");
        }
        if (!isCurrentStaff(turn.getOwnerId())) {
            turn.complete(objectMapper.createObjectNode(), Instant.now());
            return AttemptClaim.unclaimed("denied");
        }
        Instant now = Instant.now();
        String token = turn.claim(now, now.plusSeconds(ATTEMPT_LEASE_SECONDS));
        if (token == null) {
            return AttemptClaim.unclaimed("already_claimed");
        }
        turn.clearEvidence();
        return new AttemptClaim("claimed", token, turn);
    }

    public record AttemptClaim(String status, String token, ChatbotTurn turn) {
        static AttemptClaim unclaimed(String status) {
            return new AttemptClaim(status, null, null);
        }
    }

    @Transactional
    public EvidenceResponse read(Long turnId, int generation, String attemptToken,
                                 ReadRequest request) {
        ChatbotTurn turn = attempts.lock(turnId);
        if (!turn.ownsAttempt(generation, attemptToken, Instant.now())) {
            return legacy.deniedEvidence(request.lookupId());
        }
        String role = currentStaffRole(turn.getOwnerId());
        if (role == null) {
            return legacy.deniedEvidence(request.lookupId());
        }
        return legacy.read(turn, request, role);
    }

    @Transactional
    public CompletionResponse complete(Long turnId, CompletionRequest request) {
        ChatbotTurn turn = attempts.lock(turnId);
        if (!turn.ownsAttempt(request.generation(), request.attemptToken(), Instant.now())
                || !isCurrentStaff(turn.getOwnerId())) {
            return new CompletionResponse("stale", turn.getId(), turn.getStatus());
        }
        List<EvidenceResponse> evidence = legacy.readEvidence(turn.getEvidenceJson());
        Set<String> storedIds = evidence.stream().map(EvidenceResponse::evidenceId)
                .collect(java.util.stream.Collectors.toSet());
        if (request.evidenceIds().size() > 2
                || !storedIds.containsAll(request.evidenceIds())
                || !request.evidenceIds().containsAll(storedIds)) {
            throw new AiException(AiErrorCode.CHATBOT_REQUEST_INVALID, "검증된 조회 결과와 일치하지 않습니다.");
        }
        JsonNode responseJson = legacy.renderStoredEvidence(turn, request.templateCode(), request.message());
        turn.complete(responseJson, Instant.now());
        turn.getConversation().advanceContextVersion();
        return new CompletionResponse("completed", turn.getId(), turn.getStatus());
    }

    @Transactional
    public CompletionResponse fail(Long turnId, UUID eventId, int generation) {
        ChatbotTurn turn = attempts.lock(turnId);
        if (turn.getGeneration() != generation || turn.status() != Status.PROCESSING
                || outbox.findByEventIdAndTurnId(eventId, turnId).filter(event -> event.getGeneration() == generation).isEmpty()) {
            return new CompletionResponse("stale", turn.getId(), turn.getStatus());
        }
        var now=Instant.now();
        if (generation >= 2 || !isCurrentStaff(turn.getOwnerId()) || turn.isPastDeadline(now)) {
            turn.failPermanently(now);
            return new CompletionResponse("failed", turn.getId(), turn.getStatus());
        }
        turn.scheduleRetry(now.plusSeconds(TURN_DEADLINE_SECONDS));
        enqueue(turn);
        return new CompletionResponse("retry_scheduled", turn.getId(), turn.getStatus());
    }

    private boolean isCurrentStaff(Long ownerId) {
        return currentStaffRole(ownerId) != null;
    }

    private String currentStaffRole(Long ownerId) {
        String role = currentRole(ownerId);
        if (role == null || "OWNER".equals(role)) {
            return role;
        }
        if (List.of("MANAGER", "INSTRUCTOR").contains(role)
                && staffService.findActiveStaffIdByUserId(TenantContextHolder.getRequiredTenant(), ownerId).isPresent()) {
            return role;
        }
        return null;
    }

    private String currentRole(Long ownerId) {
        return authService.getActiveUserRole(ownerId).orElse(null);
    }

    static TurnResponse restrictedTurnResponse(ChatbotTurn turn) {
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(),
                turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false,
                JsonNodeFactory.instance.objectNode().put("templateCode", "limited")
                        .put("text", "현재 권한으로 이 답변을 조회할 수 없습니다."));
    }

    private TurnResponse duplicateTurnResponse(ChatbotTurn turn, Long ownerId) {
        var visible = turnResponse(turn, ownerId);
        return new TurnResponse(visible.turnId(), visible.userMessageId(), visible.assistantMessageId(),
                visible.message(), visible.createdAt(), visible.status(), visible.generation(), true, visible.response());
    }

    private TurnResponse turnResponse(ChatbotTurn turn, Long ownerId) {
        if (isSemanticAnswer(turn)) return semanticResponse(turn, semanticExecution.canView(turn, ownerId));
        return legacyResponse(turn, ownerId, currentRole(ownerId));
    }

    private static boolean isSemanticAnswer(ChatbotTurn turn) {
        return turn.getResponseJson() != null && turn.getResponseJson().path("semanticVersion").asInt() == 2;
    }

    private TurnResponse semanticResponse(ChatbotTurn turn, boolean visible) {
        if (!visible) return restrictedTurnResponse(turn);
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(),
                turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false,
                response(turn.getResponseJson()));
    }

    private TurnResponse legacyResponse(ChatbotTurn turn, Long ownerId, String role) {
        if (ChatbotReportConfirmation.isReceipt(turn) && !("OWNER".equals(role) || "MANAGER".equals(role))) {
            return restrictedTurnResponse(turn);
        }
        return legacy.history(turn, ownerId, role, response(turn.getResponseJson()));
    }

    private void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > 50) {
            throw new AiException(AiErrorCode.CHATBOT_REQUEST_INVALID, "페이지 크기는 1 이상 50 이하여야 합니다.");
        }
    }

    private static JsonNode response(JsonNode json) {
        if (json == null || json.isNull() || json.isMissingNode()) return null;
        if (!json.isObject()) throw new AiException(AiErrorCode.INVALID_TOOL);
        return json;
    }

    static String fingerprint(String message) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(message.strip().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public record ConversationResponse(Long conversationId, long contextVersion) {}

    public record ConversationItem(Long conversationId, long contextVersion, Instant updatedAt) {}

    public record ConversationPage(List<ConversationItem> items, int page, int size, boolean hasMore) {}

    public record TurnPage(List<TurnResponse> items, int page, int size, boolean hasMore) {}

    public record TurnResponse(Long turnId, Long userMessageId, Long assistantMessageId, String message,
                               Instant createdAt, String status, int generation,
                               boolean duplicate, @Schema(type = "object", nullable = true) JsonNode response) {}

    public record ClaimResponse(String claimStatus, String attemptToken, String message,
                                Map<String, Object> context) {
        static ClaimResponse of(String status) {
            return new ClaimResponse(status, null, null, Map.of());
        }
    }

    public record ReadRequest(int generation, String attemptToken, String operation,
                              Map<String, Object> arguments, String lookupId) {}

    public record EvidenceResponse(String evidenceId, String outcome, String completeness,
                                   String scope, Instant asOf, Map<String, Object> data) {}

    public record CompletionRequest(int generation, String attemptToken, String completionId,
                                    String outcome, List<String> evidenceIds, String templateCode,
                                    String message) {}

    public record CompletionResponse(String status, Long turnId, String turnStatus) {}
}
