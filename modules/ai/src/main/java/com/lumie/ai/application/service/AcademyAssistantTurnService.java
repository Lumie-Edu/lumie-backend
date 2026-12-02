package com.lumie.ai.application.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.lumie.ai.application.port.out.AcademyAssistantConversationPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantOutboxPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantTurnPersistencePort;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantOutbox;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.ai.application.dto.response.LegacyAssistantModelContext;
import com.lumie.auth.api.AuthService;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.messaging.academyassistant.AcademyAssistantTurnRequestedV1;
import com.lumie.exam.api.ExamService;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class AcademyAssistantTurnService {
    private static final long TURN_DEADLINE_SECONDS=45;
    private static final long ATTEMPT_LEASE_SECONDS=15;

    private final AcademyAssistantConversationPersistencePort conversations;
    private final AcademyAssistantTurnPersistencePort turns;
    private final AcademyAssistantOutboxPersistencePort outbox;
    private final ObjectMapper objectMapper;
    private final AuthService authService;
    private final StudentService students;
    private final StaffService staffService;
    private final ClassService classService;
    private final ExamService examService;
    private final AssignmentService assignmentService;
    private final SemanticExecutionService semanticExecution;

    @Transactional
    public ConversationResponse createConversation(String creationKey) {
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (creationKey == null || creationKey.isBlank() || creationKey.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");
        }
        var existing = conversations.findByOwnerIdAndCreationKey(ownerId, creationKey);
        if (existing.isPresent()) {
            AcademyAssistantConversation conversation = existing.get();
            return new ConversationResponse(conversation.getId(), conversation.getContextVersion());
        }
        AcademyAssistantConversation saved = conversations.saveAndFlush(
                new AcademyAssistantConversation(ownerId, creationKey, Instant.now().plus(30, ChronoUnit.DAYS)));
        return new ConversationResponse(saved.getId(), saved.getContextVersion());
    }

    @Transactional(readOnly = true)
    public ConversationPage listConversations(int page, int size) {
        validatePage(page, size);
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var result = conversations.findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(
                ownerId, Instant.now(), PageRequest.of(page, size, Sort.by("updatedAt").descending()));
        return new ConversationPage(result.getContent().stream()
                .map(item -> new ConversationItem(item.getId(), item.getContextVersion(), item.getUpdatedAt()))
                .toList(), result.getNumber(), result.getSize(), result.hasNext());
    }

    @Transactional
    public void deleteConversation(Long conversationId) {
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        AcademyAssistantConversation conversation = conversations.findByIdAndOwnerId(conversationId, ownerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        conversations.delete(conversation);
    }

    @Transactional(readOnly = true)
    public TurnPage listTurns(Long conversationId, int page, int size) {
        validatePage(page, size);
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (conversations.findByIdAndOwnerId(conversationId, ownerId)
                .filter(item -> item.getExpiresAt().isAfter(Instant.now()))
                .isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var result = turns.findAllByConversationIdOrderByCreatedAtDesc(
                conversationId, PageRequest.of(page, size, Sort.by("createdAt").descending()));
        return new TurnPage(result.getContent().stream()
                .map(turn -> turnResponse(turn, ownerId))
                .toList(), result.getNumber(), result.getSize(), result.hasNext());
    }

    @Transactional
    public TurnResponse createTurn(Long conversationId, String idempotencyKey, String message,
                                   String selectionHandle) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");
        }
        if (message == null || message.isBlank() || message.length() > 2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message must contain 1–2000 characters");
        }
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        turns.lockAdmission(TenantContextHolder.getRequiredTenantId(), ownerId);
        AcademyAssistantConversation conversation = conversations.findByIdAndOwnerIdForUpdate(conversationId, ownerId)
                .filter(item -> item.getExpiresAt().isAfter(Instant.now()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String fingerprint = fingerprint(message + "\u0000" + (selectionHandle == null ? "" : selectionHandle));

        var existing = turns.findByConversationIdAndIdempotencyKey(conversationId, idempotencyKey);
        if (existing.isPresent()) {
            AcademyAssistantTurn turn = existing.get();
            if (!turn.getRequestFingerprint().equals(fingerprint)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key was used for a different request");
            }
            return duplicateTurnResponse(turn, ownerId);
        }
        boolean semanticSelection=selectionHandle!=null && conversation.getContextJson()!=null
                && conversation.getContextJson().has("semanticV2");
        if (selectionHandle != null && !semanticSelection && !candidateHandleExists(conversation.getContextJson(), selectionHandle)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Selection is stale or outside current candidates");
        }
        if (turns.countByOwnerIdAndCreatedAtAfter(ownerId, Instant.now().minus(1, ChronoUnit.MINUTES)) >= 6) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Assistant request limit reached");
        }
        requireAvailableTurnSlot(ownerId);
        if (turns.existsByConversationIdAndStatusIn(conversationId, java.util.List.of("PENDING", "PROCESSING"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Conversation already has an active turn");
        }

        com.lumie.ai.application.dto.SemanticSelectionReceipt selectionReceipt=null;
        if (selectionHandle!=null) {
            if (semanticSelection) selectionReceipt=semanticExecution.selectCandidate(conversation,ownerId,selectionHandle);
            else rememberUserSelection(conversation,selectionHandle);
        }
        conversation.renewExpiration(Instant.now().plus(30, ChronoUnit.DAYS));

        AcademyAssistantTurn input = new AcademyAssistantTurn(
                conversation, ownerId, idempotencyKey, fingerprint, message, selectionHandle,
                Instant.now().plusSeconds(TURN_DEADLINE_SECONDS));
        if (selectionReceipt!=null) input.recordSelectionReceipt(objectMapper.valueToTree(selectionReceipt));
        AcademyAssistantTurn turn = turns.saveAndFlush(input);
        enqueue(turn);
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false, null);
    }

    private void enqueue(AcademyAssistantTurn turn) {
        UUID eventId = UUID.randomUUID();
        var event = new AcademyAssistantTurnRequestedV1(
                1, eventId.toString(), TenantContextHolder.getRequiredTenant(), turn.getId().toString(),
                turn.getGeneration(), UUID.randomUUID().toString());
        outbox.save(new AcademyAssistantOutbox(turn, turn.getGeneration(), eventId, serializeObject(event)));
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
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Transactional
    public TurnResponse retryTurn(Long conversationId, Long turnId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");
        }
        Long ownerId = UserContextHolder.getRequiredUserId();
        if (!isCurrentStaff(ownerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (conversations.findByIdAndOwnerIdForUpdate(conversationId, ownerId)
                .filter(item -> item.getExpiresAt().isAfter(Instant.now())).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        turns.lockAdmission(TenantContextHolder.getRequiredTenantId(), ownerId);
        AcademyAssistantTurn turn = turns.findByIdForUpdate(turnId)
                .filter(item -> item.getConversation().getId().equals(conversationId))
                .filter(item -> item.getOwnerId().equals(ownerId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (turn.getRetryKey() != null) {
            return duplicateTurnResponse(turn, ownerId);
        }
        if (!"FAILED".equals(turn.getStatus()) || turn.getGeneration() >= 3) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Turn is not eligible for another retry");
        }
        requireAvailableTurnSlot(ownerId);
        turn.explicitRetry(idempotencyKey, Instant.now().plusSeconds(TURN_DEADLINE_SECONDS));
        enqueue(turn);
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(),
                turn.getGeneration(), false, null);
    }

    private void requireAvailableTurnSlot(Long ownerId) {
        if (turns.countByOwnerIdAndStatusIn(ownerId, List.of("PENDING", "PROCESSING")) >= 2) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Assistant request limit reached");
        }
    }

    @Transactional
    public ClaimResponse claim(Long turnId, UUID eventId, int generation) {
        AcademyAssistantTurn turn = ownedTurn(turnId);
        if (outbox.findByEventIdAndTurnId(eventId, turnId).filter(event -> event.getGeneration() == generation).isEmpty()) {
            return ClaimResponse.of("stale_generation");
        }
        if (turn.getGeneration() != generation) {
            return ClaimResponse.of("stale_generation");
        }
        if ("COMPLETED".equals(turn.getStatus()) || "FAILED".equals(turn.getStatus())) {
            return ClaimResponse.of("completed");
        }
        if (turn.isPastDeadline(Instant.now())) {
            turn.failPermanently(Instant.now());
            return ClaimResponse.of("expired");
        }
        if (!isCurrentStaff(turn.getOwnerId())) {
            turn.complete(objectMapper.createObjectNode(), Instant.now());
            return ClaimResponse.of("denied");
        }
        Instant now = Instant.now();
        String token = turn.claim(now, now.plusSeconds(ATTEMPT_LEASE_SECONDS));
        if (token == null) {
            return ClaimResponse.of("already_claimed");
        }
        turn.clearEvidence();
        Map<String, Object> context = modelContext(turn.getConversation().getContextJson());
        if (turn.getSelectionHandle() != null) {
            context.put("userSelectionHandle", turn.getSelectionHandle());
        }
        return new ClaimResponse("claimed", token, turn.getRequestText(), context);
    }

    @Transactional
    public EvidenceResponse read(Long turnId, int generation, String attemptToken,
                                 ReadRequest request) {
        AcademyAssistantTurn turn = ownedTurn(turnId);
        if (!turn.ownsAttempt(generation, attemptToken, Instant.now())) {
            return deniedEvidence(request.lookupId());
        }
        String role = currentStaffRole(turn.getOwnerId());
        if (role == null) {
            return deniedEvidence(request.lookupId());
        }
        Map<String, Object> arguments = flattenArguments(request.arguments());
        String selectedHandle = arguments.get("selectionHandle") instanceof String handle
                ? handle : turn.getSelectionHandle();
        if (selectedHandle != null && !selectedHandle.equals(turn.getSelectionHandle())
                && !candidateHandleExists(turn.getConversation().getContextJson(), selectedHandle)) {
            return deniedEvidence(request.lookupId());
        }
        if (selectedHandle != null && turn.getSelectionHandle() == null
                && !selectedHandleAlreadyApplied(turn.getConversation().getContextJson(), selectedHandle)) {
            rememberUserSelection(turn.getConversation(), selectedHandle);
        }
        int page = Math.max(0, parsePage(arguments.get("page")));
        log.info("Academy assistant read dispatch tenantSlug={} turnId={} operation={} role={}",
                TenantContextHolder.getRequiredTenant(), turn.getId(), request.operation(), role);
        List<EvidenceResponse> previousEvidence = readEvidence(turn.getEvidenceJson());
        var duplicateRead = previousEvidence.stream()
                .filter(item -> item.evidenceId().equals(request.lookupId()))
                .findFirst();
        if (duplicateRead.isPresent()) {
            return duplicateRead.get();
        }
        if (previousEvidence.size() >= 2) {
            return deniedEvidence(request.lookupId());
        }
        EvidenceResponse response = deniedEvidence(request.lookupId());
        if ("active_student_count".equals(request.operation())) {
            if ("INSTRUCTOR".equals(role)) {
                AssistantStudentScope scope = instructorStudents(turn.getOwnerId());
                response = new EvidenceResponse(request.lookupId(), "success",
                        scope.complete() ? "complete" : "partial", "students in assigned active classes",
                        Instant.now(), Map.of("count", scope.students().size(), "hasMore", !scope.complete()));
            } else if (List.of("OWNER", "MANAGER").contains(role)) {
                response = new EvidenceResponse(request.lookupId(), "success", "complete",
                        "current active students", Instant.now(), Map.of("count", students.countActiveStudents(TenantContextHolder.getRequiredTenant())));
            } else {
                response = deniedEvidence(request.lookupId());
            }
        } else if ("active_student_list".equals(request.operation())) {
            if ("INSTRUCTOR".equals(role)) {
                AssistantStudentScope scope = instructorStudents(turn.getOwnerId());
                int start = Math.min(page * 50, scope.students().size());
                int end = Math.min(start + 50, scope.students().size());
                response = new EvidenceResponse(request.lookupId(), "success",
                        scope.complete() ? "complete" : "partial", "students in assigned active classes",
                        Instant.now(), Map.of("students", scope.students().subList(start, end),
                        "totalCount", scope.students().size(), "page", page, "size", 50,
                        "hasMore", !scope.complete() || end < scope.students().size()));
            } else if (List.of("OWNER", "MANAGER").contains(role)) {
                StudentService.AssistantStudentListData result = students.listActiveStudents(
                        TenantContextHolder.getRequiredTenant(), page, 50);
                boolean canContinue = result.hasMore() && page < 3;
                response = new EvidenceResponse(request.lookupId(), "success",
                        result.hasMore() ? "partial" : "complete", "active students page " + page,
                        Instant.now(), Map.of("students", result.students(), "totalCount", result.totalCount(),
                        "page", result.page(), "size", result.size(), "hasMore", canContinue,
                        "truncated", result.hasMore() && !canContinue));
            } else {
                response = deniedEvidence(request.lookupId());
            }
        } else if ("class_members".equals(request.operation())) {
            List<Long> permittedClassIds = permittedClassIds(role, turn.getOwnerId());
            Long classId = numericContext(turn.getConversation().getContextJson(), "selectedClassId");
            if (classId != null && permittedClassIds.contains(classId)) {
                response = classMembers(request.lookupId(), classId, page);
            } else {
                List<Map<String, Object>> matches = searchClasses(
                        permittedClassIds, stringArgument(arguments, "query"));
                CandidateProjection projection = projectCandidates(matches, "class");
                List<Map<String, Object>> candidates = projection.choices();
                String outcome = candidates.isEmpty() ? "not_found" : candidates.size() == 1 ? "success" : "ambiguous";
                response = new EvidenceResponse(request.lookupId(), outcome, "complete", "permitted classes",
                        Instant.now(), Map.of("candidates", candidates, "candidateMappings", projection.mappings()));
            }
        } else if ("distinct_class_member_count".equals(request.operation())) {
            List<Long> permittedClassIds = permittedClassIds(role, turn.getOwnerId());
            Object rawClassNames = arguments.get("classNames");
            String classNames = rawClassNames instanceof String names ? names : stringArgument(arguments, "query");
            List<Long> selectedClassIds = resolveClassNames(permittedClassIds, turn.getRequestText());
            if (selectedClassIds.isEmpty()) {
                selectedClassIds = resolveClassNames(permittedClassIds, classNames);
            }
            if (!selectedClassIds.isEmpty()) {
                Set<Long> memberIds = new java.util.HashSet<>();
                selectedClassIds.forEach(id -> memberIds.addAll(classService.getEnrolledStudentIds(
                        TenantContextHolder.getRequiredTenant(), TenantContextHolder.getRequiredTenantId(), id)));
                List<StudentService.StudentData> active = students.getStudentsByIds(
                                TenantContextHolder.getRequiredTenant(), List.copyOf(memberIds)).students().stream()
                        .filter(StudentService.StudentData::isActive).toList();
                response = new EvidenceResponse(request.lookupId(), active.isEmpty() ? "empty" : "success",
                        "complete", "distinct current students in selected classes", Instant.now(),
                        Map.of("count", active.size(), "classCount", selectedClassIds.size()));
            } else {
                response = new EvidenceResponse(request.lookupId(), "not_found", "complete",
                        "selected classes", Instant.now(), Map.of());
            }
        } else if ("resolve_student".equals(request.operation())) {
            if (!List.of("OWNER", "MANAGER", "INSTRUCTOR").contains(role)) {
                response = deniedEvidence(request.lookupId());
            } else {
                List<Map<String, Object>> matches = searchAssistantStudents(
                        turn.getOwnerId(), stringArgument(arguments, "query"));
                CandidateProjection projection = projectCandidates(matches, "student");
                List<Map<String, Object>> candidates = projection.choices();
                String outcome = candidates.isEmpty() ? "not_found" : candidates.size() == 1 ? "success" : "ambiguous";
                response = new EvidenceResponse(request.lookupId(), outcome, "complete",
                        "authorized active students", Instant.now(), Map.of("candidates", candidates,
                        "candidateMappings", projection.mappings()));
            }
        } else if ("resolve_exam".equals(request.operation())) {
            if (!List.of("OWNER", "MANAGER").contains(role)) {
                response = deniedEvidence(request.lookupId());
            } else {
                var matches = examService.searchAssistantExams(TenantContextHolder.getRequiredTenant(),
                        stringArgument(arguments, "query"));
                CandidateProjection projection = projectCandidates(matches, "exam");
                String outcome = projection.choices().isEmpty() ? "not_found"
                        : projection.choices().size() == 1 ? "success" : "ambiguous";
                response = new EvidenceResponse(request.lookupId(), outcome, "complete",
                        "tenant exams", Instant.now(), Map.of("candidates", projection.choices(),
                        "candidateMappings", projection.mappings()));
            }
        } else if ("exam_statistics".equals(request.operation())
                || "student_exam_scores".equals(request.operation())) {
            if (!List.of("OWNER", "MANAGER").contains(role)) {
                response = deniedEvidence(request.lookupId());
            } else if ("student_exam_scores".equals(request.operation())) {
                Long studentId = numericContext(turn.getConversation().getContextJson(), "selectedStudentId");
                Long examId = numericContext(turn.getConversation().getContextJson(), "selectedExamId");
                if (hasNewNamedTarget(turn, arguments, "selectedExamName")) examId = null;
                if (examId == null) {
                    var exams = examService.searchAssistantExams(TenantContextHolder.getRequiredTenant(),
                            stringArgument(arguments, "query"));
                    if (exams.size() > 1) {
                        CandidateProjection projection = projectCandidates(exams, "exam");
                        response = new EvidenceResponse(request.lookupId(), "ambiguous", "complete",
                                "tenant exams", Instant.now(), Map.of("candidates", projection.choices(),
                                "candidateMappings", projection.mappings()));
                    } else if (exams.isEmpty()) {
                        response = new EvidenceResponse(request.lookupId(), "not_found", "complete",
                                "tenant exams", Instant.now(), Map.of());
                    } else {
                        examId = exams.getFirst().id();
                    }
                }
                if (examId != null) {
                    if (studentId == null) {
                        response = deniedEvidence(request.lookupId());
                    } else {
                        var student = students.getStudent(TenantContextHolder.getRequiredTenant(), studentId)
                                .filter(StudentService.StudentData::isActive);
                        if (student.isEmpty()) {
                            response = new EvidenceResponse(request.lookupId(), "not_found", "complete",
                                    "selected active student", Instant.now(), Map.of());
                        } else {
                            var scores = examService.getAssistantStudentScores(
                                    TenantContextHolder.getRequiredTenant(), examId, studentId);
                            response = new EvidenceResponse(request.lookupId(), scores.isEmpty() ? "empty" : "success",
                                    "complete", "selected student exam results", Instant.now(), Map.of("scores", scores));
                        }
                    }
                }
            } else {
                Long examId = numericContext(turn.getConversation().getContextJson(), "selectedExamId");
                if (hasNewNamedTarget(turn, arguments, "selectedExamName")) examId = null;
                if (examId == null) {
                    List<ExamService.AssistantExamData> matches = examService.searchAssistantExams(
                            TenantContextHolder.getRequiredTenant(), stringArgument(arguments, "query"));
                    if (matches.isEmpty()) {
                        response = new EvidenceResponse(request.lookupId(), "not_found", "complete",
                                "tenant exams", Instant.now(), Map.of());
                    } else if (matches.size() > 1) {
                        CandidateProjection projection = projectCandidates(matches, "exam");
                        response = new EvidenceResponse(request.lookupId(), "ambiguous", "complete",
                                "tenant exams", Instant.now(), Map.of("candidates", projection.choices(),
                                "candidateMappings", projection.mappings()));
                    } else {
                        ExamService.AssistantExamData match = matches.getFirst();
                        examId = match.id();
                        Map<String, Object> nextContext = new java.util.HashMap<>(
                                context(turn.getConversation().getContextJson()));
                        nextContext.put("selectedExamId", examId);
                        nextContext.put("selectedExamName", match.name());
                        turn.getConversation().updateContext(serialize(nextContext));
                    }
                }
                if (examId != null && "exam_statistics".equals(request.operation())) {
                    String classNames = stringArgument(arguments, "classNames");
                    List<Long> scopedClasses = classNames.isBlank() ? List.of()
                            : resolveClassNames(permittedClassIds(role, turn.getOwnerId()), classNames);
                    if (!classNames.isBlank()) {
                        var explicitClasses = resolveClassNames(permittedClassIds(role, turn.getOwnerId()), turn.getRequestText());
                        if (!explicitClasses.isEmpty()) scopedClasses = explicitClasses;
                        classNames = scopedClasses.stream().map(id -> classService.getClass(TenantContextHolder.getRequiredTenant(), id).orElseThrow().name())
                                .distinct().collect(java.util.stream.Collectors.joining(","));
                    }
                    if (!stringArgument(arguments, "classNames").isBlank() && scopedClasses.isEmpty()) {
                        response = new EvidenceResponse(request.lookupId(), "not_found", "complete",
                                "requested exam classes", Instant.now(), Map.of());
                    } else {
                        var statistics = examService.getAssistantExamStatistics(
                                TenantContextHolder.getRequiredTenant(), examId);
                        if (!scopedClasses.isEmpty()) {
                            Set<Long> members = new java.util.HashSet<>();
                            scopedClasses.forEach(classId -> members.addAll(classService.getEnrolledStudentIds(
                                    TenantContextHolder.getRequiredTenant(), TenantContextHolder.getRequiredTenantId(), classId)));
                            var grades = examService.getStudentGradesForAssignment(TenantContextHolder.getRequiredTenant(), examId)
                                    .stream().filter(grade -> members.contains(grade.studentId())).toList();
                            var distribution = new java.util.TreeMap<Integer, Long>();
                            grades.forEach(grade -> distribution.merge(grade.score(), 1L, Long::sum));
                            Double average = grades.isEmpty() ? null : grades.stream().mapToInt(ExamService.StudentGradeData::score).average().orElseThrow();
                            statistics = new ExamService.AssistantExamStatisticsData(grades.size(), average, distribution, statistics.asOf());
                        }
                        Object scoreBelow = arguments.get("scoreBelow");
                        if (scoreBelow instanceof Number threshold) {
                            int upper = threshold.intValue();
                            if (upper < 0 || upper > 10000 || threshold.doubleValue() != upper) {
                                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid score bound");
                            }
                            var distribution = new java.util.TreeMap<Integer, Long>();
                            statistics.scoreDistribution().forEach((score, count) -> {
                                if (score < upper) distribution.put(score, count);
                            });
                            long count = distribution.values().stream().mapToLong(Long::longValue).sum();
                            double total = distribution.entrySet().stream()
                                    .mapToDouble(entry -> (double) entry.getKey() * entry.getValue()).sum();
                            statistics = new ExamService.AssistantExamStatisticsData(count,
                                    count == 0 ? null : total / count, distribution, statistics.asOf());
                        }
                        response = new EvidenceResponse(request.lookupId(),
                                statistics.resultCount() == 0 ? "empty" : "success", "complete",
                                scoreBelow instanceof Number ? "official exam results below " + scoreBelow : "official exam results", Instant.parse(statistics.asOf()),
                                Map.of("resultCount", statistics.resultCount(),
                                        "averageScore", statistics.averageScore() == null ? "unavailable" : statistics.averageScore(),
                                        "scoreDistribution", statistics.scoreDistribution(), "classNames", classNames));
                    }
                }
            }
        } else if ("resolve_assignment".equals(request.operation())
                || "assignment_submission_statistics".equals(request.operation())) {
            if (!List.of("OWNER", "MANAGER", "INSTRUCTOR").contains(role)) {
                response = deniedEvidence(request.lookupId());
            } else if ("resolve_assignment".equals(request.operation())) {
                List<Long> classIds = "INSTRUCTOR".equals(role)
                        ? instructorClassIds(turn.getOwnerId()) : allClassIds();
                var matches = assignmentService.searchAssistantAssignments(
                        TenantContextHolder.getRequiredTenant(), classIds,
                        stringArgument(arguments, "query"), page, 50);
                CandidateProjection projection = projectCandidates(matches, "assignment");
                String outcome = projection.choices().isEmpty() ? "not_found"
                        : projection.choices().size() == 1 ? "success" : "ambiguous";
                response = new EvidenceResponse(request.lookupId(), outcome, "complete",
                        "tenant assignments", Instant.now(), Map.of("candidates", projection.choices(),
                        "candidateMappings", projection.mappings()));
            } else {
                Long assignmentId = numericContext(turn.getConversation().getContextJson(), "selectedAssignmentId");
                if (hasNewNamedTarget(turn, arguments, "selectedAssignmentName")) assignmentId = null;
                Long selectedClassId = numericContext(turn.getConversation().getContextJson(),
                        "selectedAssignmentClassId");
                if (assignmentId == null) {
                    List<Long> classIds = "INSTRUCTOR".equals(role)
                            ? instructorClassIds(turn.getOwnerId()) : allClassIds();
                    List<AssignmentService.AssistantAssignmentData> matches = assignmentService.searchAssistantAssignments(
                            TenantContextHolder.getRequiredTenant(), classIds,
                            stringArgument(arguments, "query"), page, 50);
                    if (matches.isEmpty()) {
                        response = new EvidenceResponse(request.lookupId(), "not_found", "complete",
                                "tenant assignments", Instant.now(), Map.of());
                    } else if (matches.size() > 1) {
                        CandidateProjection projection = projectCandidates(matches, "assignment");
                        response = new EvidenceResponse(request.lookupId(), "ambiguous", "complete",
                                "tenant assignments", Instant.now(), Map.of("candidates", projection.choices(),
                                "candidateMappings", projection.mappings()));
                    } else {
                        AssignmentService.AssistantAssignmentData match = matches.getFirst();
                        assignmentId = match.id();
                        selectedClassId = match.classId();
                        Map<String, Object> nextContext = new java.util.HashMap<>(
                                context(turn.getConversation().getContextJson()));
                        nextContext.put("selectedAssignmentId", assignmentId);
                        nextContext.put("selectedAssignmentName", match.name());
                        if (selectedClassId != null) {
                            nextContext.put("selectedAssignmentClassId", selectedClassId);
                        }
                        turn.getConversation().updateContext(serialize(nextContext));
                    }
                }
                boolean classAllowed = !"INSTRUCTOR".equals(role)
                        || (selectedClassId != null && instructorClassIds(turn.getOwnerId()).contains(selectedClassId));
                if ("not_found".equals(response.outcome()) || "ambiguous".equals(response.outcome())) {
                    // The query did not identify exactly one assignment; preserve that state.
                } else if (!classAllowed || assignmentId == null || assignmentService.getAssignment(
                        TenantContextHolder.getRequiredTenant(), assignmentId).isEmpty()) {
                    response = new EvidenceResponse(request.lookupId(), "not_found", "complete",
                            "tenant assignment", Instant.now(), Map.of());
                } else {
                    boolean instructorScope = "INSTRUCTOR".equals(role);
                    var visibleStudents = instructorScope ? instructorStudents(turn.getOwnerId()) : null;
                    boolean scopeComplete = visibleStudents == null || visibleStudents.complete();
                    var statistics = instructorScope
                            ? assignmentService.getAssistantSubmissionStats(TenantContextHolder.getRequiredTenant(), assignmentId,
                                    visibleStudents.students().stream().map(StudentService.AssistantStudentData::id).toList())
                            : assignmentService.getAssistantSubmissionStats(TenantContextHolder.getRequiredTenant(), assignmentId);
                    List<StudentService.StudentData> unsubmitted = students.getStudentsByIds(
                                    TenantContextHolder.getRequiredTenant(), statistics.unsubmittedStudentIds())
                            .students();
                    response = new EvidenceResponse(request.lookupId(), statistics.recipientCount() == 0
                            ? "empty" : "success", scopeComplete ? "complete" : "partial", "assignment recipient roster", Instant.now(),
                            Map.of("recipientCount", statistics.recipientCount(),
                                    "classId", selectedClassId == null ? 0L : selectedClassId,
                                    "instructorScope", instructorScope,
                                    "scopeComplete", scopeComplete,
                                    "visibilityStudentIds", instructorScope ? statistics.recipientStudentIds() : List.of(),
                                    "submittedCount", statistics.submittedCount(),
                                    "unsubmitted", unsubmitted.stream().map(student -> Map.of(
                                            "id", student.id(), "studentName", student.studentName())).toList()));
                }
            }
        } else {
            response = new EvidenceResponse(request.lookupId(), "not_found", "not_applicable",
                    "unsupported read operation", Instant.now(), Map.of());
        }
        List<EvidenceResponse> evidence = previousEvidence;
        String evidenceId = response.evidenceId();
        evidence.removeIf(item -> item.evidenceId().equals(evidenceId));
        evidence.add(response);
        turn.replaceEvidence(serializeObject(evidence.size() == 1 ? response : evidence));
        if ("success".equals(response.outcome()) || "ambiguous".equals(response.outcome())) {
            Map<String, Object> nextContext = new java.util.HashMap<>(context(turn.getConversation().getContextJson()));
            nextContext.put("lastOperation", request.operation());
            nextContext.put("filters", safeContextFilters(arguments.get("filters")));
            if ("exam_statistics".equals(request.operation()) && response.data().get("classNames") instanceof String names && !names.isBlank()) {
                Map<String, Object> scopedFilters = new java.util.HashMap<>(safeContextFilters(arguments.get("filters")));
                scopedFilters.put("classNames", names);
                nextContext.put("filters", scopedFilters);
            }
            Object candidates = response.data().get("candidates");
            Object mappings = response.data().get("candidateMappings");
            if (candidates instanceof List<?> && mappings instanceof List<?>) {
                nextContext.put("candidates", candidates);
                nextContext.put("candidateMappings", mappings);
                nextContext.put("selectedHandles", List.of());
                nextContext.put("selectionTarget", selectionTarget(request.operation()));
            } else {
                nextContext.remove("candidates");
                nextContext.remove("candidateMappings");
                nextContext.remove("selectionTarget");
                Object hasMore = response.data().get("hasMore");
                Object currentPage = response.data().get("page");
                if ("active_student_list".equals(request.operation())
                        && Boolean.TRUE.equals(hasMore) && currentPage instanceof Number number) {
                    nextContext.put("nextPage", number.intValue() + 1);
                    nextContext.put("filters", Map.of("page", number.intValue() + 1));
                } else {
                    nextContext.remove("nextPage");
                }
            }
            nextContext.put("scope", response.scope());
            turn.getConversation().updateContext(serialize(nextContext));
        }
        return response;
    }

    @Transactional
    public CompletionResponse complete(Long turnId, CompletionRequest request) {
        AcademyAssistantTurn turn = ownedTurn(turnId);
        if (!turn.ownsAttempt(request.generation(), request.attemptToken(), Instant.now())
                || !isCurrentStaff(turn.getOwnerId())) {
            return new CompletionResponse("stale", turn.getId(), turn.getStatus());
        }
        List<EvidenceResponse> evidence = readEvidence(turn.getEvidenceJson());
        Set<String> storedIds = evidence.stream().map(EvidenceResponse::evidenceId)
                .collect(java.util.stream.Collectors.toSet());
        if (request.evidenceIds().size() > 2
                || !storedIds.containsAll(request.evidenceIds())
                || !request.evidenceIds().containsAll(storedIds)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unverified evidence reference");
        }
        JsonNode responseJson = renderStoredEvidence(turn, request.templateCode(), request.message());
        turn.complete(responseJson, Instant.now());
        turn.getConversation().advanceContextVersion();
        return new CompletionResponse("completed", turn.getId(), turn.getStatus());
    }

    @Transactional
    public CompletionResponse fail(Long turnId, UUID eventId, int generation) {
        AcademyAssistantTurn turn = ownedTurn(turnId);
        if (turn.getGeneration() != generation || !"PROCESSING".equals(turn.getStatus())
                || outbox.findByEventIdAndTurnId(eventId, turnId).filter(event -> event.getGeneration() == generation).isEmpty()) {
            return new CompletionResponse("stale", turn.getId(), turn.getStatus());
        }
        var now=Instant.now();
        if (generation >= 2 || !isCurrentStaff(turn.getOwnerId()) || turn.isPastDeadline(now)) {
            turn.failPermanently(now);
            return new CompletionResponse("failed", turn.getId(), turn.getStatus());
        }
        turn.scheduleRetry(now.plusSeconds(TURN_DEADLINE_SECONDS));
        UUID retryEventId = UUID.randomUUID();
        var event = new AcademyAssistantTurnRequestedV1(
                1, retryEventId.toString(), TenantContextHolder.getRequiredTenant(), turn.getId().toString(),
                turn.getGeneration(), UUID.randomUUID().toString());
        outbox.save(new AcademyAssistantOutbox(turn, turn.getGeneration(), retryEventId, serializeObject(event)));
        return new CompletionResponse("retry_scheduled", turn.getId(), turn.getStatus());
    }

    private AcademyAssistantTurn ownedTurn(Long turnId) {
        return turns.findByIdForUpdate(turnId)
                .filter(turn -> turn.getConversation().getOwnerId().equals(turn.getOwnerId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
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

    private int parsePage(Object value) {
        if (value instanceof Number number && number.intValue() >= 0) {
            return number.intValue();
        }
        return 0;
    }

    private String stringArgument(Map<String, Object> arguments, String key) {
        Object value = arguments.get(key);
        return value instanceof String text ? text.strip() : "";
    }

    private Map<String, Object> flattenArguments(Map<String, Object> input) {
        Map<String, Object> flattened = new java.util.HashMap<>(input);
        Object rawFilters = input.get("filters");
        if (rawFilters instanceof Map<?, ?> filters) {
            filters.forEach((key, value) -> {
                if (key instanceof String name) {
                    flattened.putIfAbsent(name, value);
                }
            });
        }
        return flattened;
    }

    private Map<String, Object> safeContextFilters(Object filtersObject) {
        if (!(filtersObject instanceof Map<?, ?> filters)) {
            return Map.of();
        }
        Object page = filters.get("page");
        Map<String, Object> safe = new java.util.HashMap<>();
        if (page instanceof Number number && number.intValue() >= 0 && number.intValue() <= 3) {
            safe.put("page", number.intValue());
        }
        Object scoreBelow = filters.get("scoreBelow");
        if (scoreBelow instanceof Number number && number.intValue() >= 0 && number.intValue() <= 10000
                && number.doubleValue() == number.intValue()) {
            safe.put("scoreBelow", number.intValue());
        }
        if (filters.get("classNames") instanceof String names && names.length() <= 200) {
            safe.put("classNames", names);
        }
        return safe;
    }

    private boolean candidateHandleExists(JsonNode contextJson, String handle) {
        Map<String, Object> current = context(contextJson);
        Object rawSelectedHandles = current.get("selectedHandles");
        if (rawSelectedHandles instanceof List<?> selected
                && selected.stream().anyMatch(value -> handle.equals(String.valueOf(value)))) {
            return true;
        }
        Object rawMappings = current.get("candidateMappings");
        if (!(rawMappings instanceof List<?> mappings)) {
            return false;
        }
        return mappings.stream().filter(Map.class::isInstance).map(Map.class::cast)
                .map(candidate -> candidate.get("handle"))
                .anyMatch(candidateHandle -> handle.equals(String.valueOf(candidateHandle)));
    }

    private boolean selectedHandleAlreadyApplied(JsonNode contextJson, String handle) {
        Object values = context(contextJson).get("selectedHandles");
        return values instanceof List<?> selected
                && selected.stream().anyMatch(value -> handle.equals(String.valueOf(value)));
    }

    private void rememberUserSelection(AcademyAssistantConversation conversation, String handle) {
        Map<String, Object> current = new java.util.HashMap<>(context(conversation.getContextJson()));
        Object rawMappings = current.get("candidateMappings");
        if (!(rawMappings instanceof List<?> mappings)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Selection candidates expired");
        }
        Map<?, ?> candidate = mappings.stream().filter(Map.class::isInstance).map(Map.class::cast)
                .filter(item -> handle.equals(String.valueOf(item.get("handle"))))
                .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "Selection is stale or outside current candidates"));
        String target = String.valueOf(current.getOrDefault("selectionTarget", current.get("lastOperation")));
        if ("student".equals(target) || "resolve_student".equals(target)) {
            current.put("selectedStudentId", candidate.get("resourceId"));
            current.put("selectedStudentName", candidate.get("name"));
        } else if ("exam".equals(target) || "resolve_exam".equals(target)
                || "exam_statistics".equals(target) || "student_exam_scores".equals(target)) {
            current.put("selectedExamId", candidate.get("resourceId"));
            current.put("selectedExamName", candidate.get("name"));
        } else if ("assignment".equals(target) || "resolve_assignment".equals(target)) {
            current.put("selectedAssignmentId", candidate.get("resourceId"));
            current.put("selectedAssignmentName", candidate.get("name"));
            current.put("selectedAssignmentClassId", candidate.get("resourceClassId"));
        } else if ("class".equals(target) || "class_members".equals(target)) {
            current.put("selectedClassId", candidate.get("resourceId"));
            current.put("selectedClassName", candidate.get("name"));
        }
        current.remove("candidates");
        current.remove("candidateMappings");
        List<String> selectedHandles = new java.util.ArrayList<>();
        Object existingHandles = current.get("selectedHandles");
        if (existingHandles instanceof List<?> existing) {
            existing.stream().map(String::valueOf).forEach(selectedHandles::add);
        }
        if (!selectedHandles.contains(handle)) {
            selectedHandles.add(handle);
        }
        current.put("selectedHandles", selectedHandles);
        current.remove("selectionTarget");
        conversation.updateContext(serialize(current));
    }

    private String selectionTarget(String operation) {
        return switch (operation) {
            case "class_members" -> "class";
            case "resolve_student" -> "student";
            case "resolve_exam", "exam_statistics", "student_exam_scores" -> "exam";
            case "resolve_assignment", "assignment_submission_statistics" -> "assignment";
            default -> "resource";
        };
    }

    private boolean hasNewNamedTarget(AcademyAssistantTurn turn, Map<String, Object> arguments, String nameKey) {
        String query = stringArgument(arguments, "query");
        Object selected = context(turn.getConversation().getContextJson()).get(nameKey);
        return !query.isBlank() && (!(selected instanceof String name) || !query.equalsIgnoreCase(name.strip()));
    }

    private Long numericContext(JsonNode contextJson, String key) {
        Object value = context(contextJson).get(key);
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private List<Long> allClassIds() {
        String slug = TenantContextHolder.getRequiredTenant();
        List<Long> ids = new java.util.ArrayList<>();
        for (int page = 0; page < 20; page++) {
            ClassService.ClassListData classes = classService.getAllClasses(slug, page, 50);
            ids.addAll(classes.classes().stream().map(ClassService.ClassData::id).toList());
            if ((page + 1) * (long) classes.size() >= classes.totalCount()) {
                return List.copyOf(ids);
            }
        }
        return List.copyOf(ids);
    }

    private List<Long> permittedClassIds(String role, Long ownerId) {
        if ("INSTRUCTOR".equals(role)) {
            return instructorClassIds(ownerId);
        }
        if (List.of("OWNER", "MANAGER").contains(role)) {
            return allClassIds();
        }
        return List.of();
    }

    private List<Map<String, Object>> searchClasses(List<Long> ids, String keyword) {
        String slug = TenantContextHolder.getRequiredTenant();
        String normalized = keyword.toLowerCase(java.util.Locale.ROOT);
        return ids.stream().map(id -> classService.getClass(slug, id).orElse(null))
                .filter(java.util.Objects::nonNull)
                .filter(item -> item.name().toLowerCase(java.util.Locale.ROOT).contains(normalized))
                .limit(20)
                .map(item -> Map.<String, Object>of("id", item.id(), "name", item.name()))
                .toList();
    }

    private CandidateProjection projectCandidates(List<?> source, String resourceType) {
        List<Map<String, Object>> choices = new java.util.ArrayList<>();
        List<Map<String, Object>> mappings = new java.util.ArrayList<>();
        for (Object item : source) {
            Map<String, Object> candidate = objectMapper.convertValue(item, new TypeReference<Map<String, Object>>() {});
            Object resourceId = candidate.get("id");
            Object name = candidate.getOrDefault("name", candidate.get("studentName"));
            if (!(resourceId instanceof Number) || !(name instanceof String)) {
                continue;
            }
            String handle = UUID.randomUUID().toString();
            Map<String, Object> choice = new java.util.LinkedHashMap<>();
            choice.put("handle", handle);
            choice.put("name", name);
            copyCandidateField(candidate, choice, "category");
            copyCandidateField(candidate, choice, "className");
            copyCandidateField(candidate, choice, "classNames");
            Map<String, Object> mapping = new java.util.LinkedHashMap<>();
            mapping.put("handle", handle);
            mapping.put("resourceType", resourceType);
            mapping.put("resourceId", resourceId);
            mapping.put("name", name);
            if (candidate.get("classId") instanceof Number classId) {
                mapping.put("resourceClassId", classId);
            }
            choices.add(Map.copyOf(choice));
            mappings.add(Map.copyOf(mapping));
        }
        return new CandidateProjection(List.copyOf(choices), List.copyOf(mappings));
    }

    private void copyCandidateField(Map<String, Object> source, Map<String, Object> target, String field) {
        Object value = source.get(field);
        if (value != null) {
            target.put(field, value);
        }
    }

    private List<Long> resolveClassNames(List<Long> allowedIds, String phrase) {
        if (phrase == null || phrase.isBlank()) {
            return List.of();
        }
        String normalized = phrase.toLowerCase(java.util.Locale.ROOT);
        String slug = TenantContextHolder.getRequiredTenant();
        return allowedIds.stream()
                .map(id -> classService.getClass(slug, id).orElse(null))
                .filter(java.util.Objects::nonNull)
                .filter(classData -> normalized.contains(classData.name().toLowerCase(java.util.Locale.ROOT)))
                .map(ClassService.ClassData::id)
                .distinct()
                .limit(10)
                .toList();
    }

    private EvidenceResponse classMembers(String lookupId, Long classId, int page) {
        String slug = TenantContextHolder.getRequiredTenant();
        var classData = classService.getClass(slug, classId);
        if (classData.isEmpty()) {
            return new EvidenceResponse(lookupId, "not_found", "complete", "permitted class", Instant.now(), Map.of());
        }
        List<Long> studentIds = classService.getEnrolledStudentIds(
                slug, TenantContextHolder.getRequiredTenantId(), classId);
        List<StudentService.AssistantStudentData> allMembers = students.getStudentsByIds(slug, studentIds).students().stream()
                .filter(StudentService.StudentData::isActive)
                .map(student -> new StudentService.AssistantStudentData(student.id(), student.studentName(), true))
                .toList();
        int start = Math.min(page * 50, allMembers.size());
        int end = Math.min(start + 50, allMembers.size());
        boolean hasMore = end < allMembers.size() && page < 3;
        boolean truncated = end < allMembers.size() && !hasMore;
        return new EvidenceResponse(lookupId, allMembers.isEmpty() ? "empty" : "success",
                truncated ? "partial" : "complete", "current members of " + classData.get().name(),
                Instant.now(), Map.of("classId", classId, "students", allMembers.subList(start, end), "totalCount", allMembers.size(),
                        "page", page, "size", 50, "hasMore", hasMore, "truncated", truncated));
    }

    private List<Long> instructorClassIds(Long ownerId) {
        String slug = TenantContextHolder.getRequiredTenant();
        var staffId = staffService.findActiveStaffIdByUserId(slug, ownerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        List<Long> ids = new java.util.ArrayList<>();
        for (int page = 0; page < 20; page++) {
            ClassService.ClassListData classes = classService.getClassesByTeacher(slug, staffId, page, 50);
            ids.addAll(classes.classes().stream().map(ClassService.ClassData::id).toList());
            if ((page + 1) * (long) classes.size() >= classes.totalCount()) {
                return List.copyOf(ids);
            }
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Assigned class scope is too large");
    }

    private void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page size must be between 1 and 50");
        }
    }

    private AssistantStudentScope instructorStudents(Long ownerId) {
        String slug = TenantContextHolder.getRequiredTenant();
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        var staffId = staffService.findActiveStaffIdByUserId(slug, ownerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        TreeSet<Long> studentIds = new TreeSet<>();
        int page = 0;
        boolean complete = true;
        while (page < 20) {
            ClassService.ClassListData classes = classService.getClassesByTeacher(slug, staffId, page, 50);
            for (ClassService.ClassData assignedClass : classes.classes()) {
                studentIds.addAll(classService.getEnrolledStudentIds(slug, tenantId, assignedClass.id()));
            }
            if ((page + 1) * (long) classes.size() >= classes.totalCount()) {
                break;
            }
            page++;
        }
        if (page == 20) {
            complete = false;
        }
        var result = students.getStudentsByIds(slug, List.copyOf(studentIds));
        List<StudentService.AssistantStudentData> visible = result.students().stream()
                .filter(StudentService.StudentData::isActive)
                .map(student -> new StudentService.AssistantStudentData(
                        student.id(), student.studentName(), student.isActive()))
                .sorted(java.util.Comparator.comparing(StudentService.AssistantStudentData::id))
                .toList();
        return new AssistantStudentScope(visible, complete);
    }

    private List<Map<String, Object>> searchAssistantStudents(Long ownerId, String keyword) {
        String slug = TenantContextHolder.getRequiredTenant();
        List<Long> userIds = students.searchUserIds(slug, keyword);
        List<StudentService.StudentData> found = students.getStudentsByUserIds(slug, userIds).students().stream()
                .filter(StudentService.StudentData::isActive).toList();
        List<Long> allowedClassIds = "INSTRUCTOR".equals(currentRole(ownerId))
                ? instructorClassIds(ownerId) : null;
        Set<Long> allowed = allowedClassIds == null ? Set.of()
                : new java.util.HashSet<>(instructorStudents(ownerId).students().stream()
                        .map(StudentService.AssistantStudentData::id).toList());
        List<StudentService.StudentData> visible = allowedClassIds == null ? found
                : found.stream().filter(student -> allowed.contains(student.id())).toList();
        Map<Long, List<String>> classNames = classService.getEnrolledClassesForStudents(
                        slug, visible.stream().map(StudentService.StudentData::id).toList()).stream()
                .filter(row -> allowedClassIds == null || allowedClassIds.contains(row.classId()))
                .collect(java.util.stream.Collectors.groupingBy(
                        ClassService.EnrolledClassData::studentId,
                        java.util.stream.Collectors.mapping(ClassService.EnrolledClassData::className,
                                java.util.stream.Collectors.toList())));
        return visible.stream()
                .sorted(java.util.Comparator.comparing(StudentService.StudentData::studentName,
                                java.util.Comparator.nullsLast(String::compareTo))
                        .thenComparing(StudentService.StudentData::id))
                .limit(20)
                .map(student -> Map.<String, Object>of(
                        "id", student.id(),
                        "name", student.studentName(),
                        "classNames", classNames.getOrDefault(student.id(), List.of())))
                .toList();
    }

    private EvidenceResponse deniedEvidence(String lookupId) {
        return new EvidenceResponse(lookupId, "denied", "not_applicable", "access denied", Instant.now(), Map.of());
    }

    private static String asOfSuffix(Instant asOf) {
        return "\n조회 기준: " + java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'KST'")
                .withZone(java.time.ZoneId.of("Asia/Seoul")).format(asOf);
    }

    private String textWithStoredAsOf(String text, Map<?, ?> response) {
        return response.get("asOf") instanceof String asOf ? text + asOfSuffix(Instant.parse(asOf)) : text;
    }

    private JsonNode renderStoredEvidence(AcademyAssistantTurn turn, String templateCode, String message) {
        JsonNode rendered = renderEvidenceBody(turn, templateCode, message);
        if (rendered instanceof com.fasterxml.jackson.databind.node.ObjectNode object
                && rendered.path("asOf").isTextual() && rendered.path("text").isTextual()) {
            object.put("text", rendered.path("text").asText() + asOfSuffix(Instant.parse(rendered.path("asOf").asText())));
        }
        return rendered;
    }

    private JsonNode renderEvidenceBody(AcademyAssistantTurn turn, String templateCode, String message) {
        if ("clarification".equals(templateCode)) {
            String clarification = message == null || message.isBlank()
                    ? "대상이나 기간을 더 알려 주세요." : message.strip();
            return serialize(Map.of("templateCode", templateCode, "text", clarification));
        }
        if ("unsupported".equals(templateCode)) {
            return serialize(Map.of("templateCode", templateCode, "text", "이 요청은 현재 지원하지 않습니다."));
        }
        List<EvidenceResponse> evidences = readEvidence(turn.getEvidenceJson());
        if ("unavailable".equals(templateCode) && !evidences.isEmpty()
                && message != null && message.startsWith("failed:")) {
            List<String> failed = java.util.Arrays.stream(message.substring("failed:".length()).split(","))
                    .map(operation -> switch (operation) {
                        case "active_student_count", "active_student_list" -> "학생 현황";
                        case "exam_statistics", "student_exam_scores", "resolve_exam" -> "시험 결과";
                        case "assignment_submission_statistics", "resolve_assignment" -> "과제 제출 현황";
                        case "class_members", "distinct_class_member_count" -> "수강 현황";
                        default -> "요청 항목";
                    }).distinct().map(label -> label + " 조회에 실패했습니다. 값을 확인하지 못했습니다.").toList();
            String text = evidences.stream().map(this::summarizeEvidence)
                    .collect(java.util.stream.Collectors.joining("\n")) + "\n" + String.join("\n", failed);
            return serialize(Map.of("templateCode", "unavailable", "text", text,
                    "evidenceIds", evidences.stream().map(EvidenceResponse::evidenceId).toList()));
        }
        if (evidences.size() > 1) {
            List<String> sections = evidences.stream().map(this::summarizeEvidence).toList();
            return serialize(Map.of("templateCode", "facts", "text", String.join("\n", sections),
                    "evidenceIds", evidences.stream().map(EvidenceResponse::evidenceId).toList()));
        }
        if (turn.getEvidenceJson() == null) {
            return serialize(Map.of("templateCode", "unavailable", "text", "조회 결과를 확인할 수 없습니다."));
        }
        try {
            EvidenceResponse evidence = objectMapper.treeToValue(turn.getEvidenceJson(), EvidenceResponse.class);
            if ("ambiguous".equals(evidence.outcome())) {
                Object rawCandidates = evidence.data().get("candidates");
                List<?> candidates = rawCandidates instanceof List<?> list ? list : List.of();
                List<String> labels = candidateDisplayLabels(candidates);
                String text = labels.isEmpty() ? "여러 후보가 있습니다. 대상을 더 구체적으로 알려 주세요."
                        : "여러 후보가 있습니다. " + String.join(", ", labels) + " 중에서 골라 주세요.";
                return serialize(Map.of("templateCode", "clarification", "text", text,
                        "choices", candidates, "scope", evidence.scope()));
            }
            if ("not_found".equals(evidence.outcome())) {
                return serialize(Map.of("templateCode", "facts", "text", "일치하는 대상을 찾지 못했습니다.",
                        "scope", evidence.scope()));
            }
            if ("empty".equals(evidence.outcome())) {
                if (evidence.scope().startsWith("official exam results")) {
                    String classLabel = String.valueOf(evidence.data().getOrDefault("classNames", ""));
                    String condition = evidence.scope().startsWith("official exam results below ")
                            ? evidence.scope().substring("official exam results below ".length()) + "점 미만 · " : "";
                    return serialize(Map.of("templateCode", "facts", "text",
                            (classLabel.isBlank() ? "" : classLabel + " · ") + condition
                                    + "응시 " + evidence.data().getOrDefault("resultCount", 0) + "명 · 평균을 계산할 수 없습니다.",
                            "scope", evidence.scope(), "asOf", evidence.asOf().toString(),
                            "evidenceId", evidence.evidenceId()));
                }
                if ("assignment recipient roster".equals(evidence.scope())) {
                    return serialize(Map.of("templateCode", "facts", "text",
                            (Boolean.TRUE.equals(evidence.data().get("instructorScope")) ? "확인 가능한 담당 학생 범위 · " : "")
                                    + "제출 0/0명 · 대상 0명 · 제출률을 계산할 수 없습니다.", "scope", evidence.scope(),
                            "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
                }
                if (evidence.scope().startsWith("current members of ")) {
                    return serialize(Map.of("templateCode", "facts", "text", "현재 수강생은 0명입니다.",
                            "scope", evidence.scope(), "items", List.of(), "count", 0,
                            "hasMore", false, "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
                }
                return serialize(Map.of("templateCode", "facts", "text", "대상은 확인했지만 결과가 없습니다.",
                        "scope", evidence.scope()));
            }
            if ("assignment recipient roster".equals(evidence.scope())) {
                Object unsubmittedData = evidence.data().get("unsubmitted");
                List<?> unsubmitted = unsubmittedData instanceof List<?> list ? list : List.of();
                List<String> names = unsubmitted.stream().filter(Map.class::isInstance).map(Map.class::cast)
                        .map(student -> student.get("studentName"))
                        .filter(String.class::isInstance).map(String.class::cast).toList();
                String visibleScope = Boolean.TRUE.equals(evidence.data().get("instructorScope"))
                        ? (Boolean.FALSE.equals(evidence.data().get("scopeComplete")) ? "확인된 일부 담당 학생 중 과제 대상 기준 · " : "현재 담당 학생 중 과제 대상 기준 · ") : "";
                Object recipients = evidence.data().get("recipientCount");
                Object submitted = evidence.data().get("submittedCount");
                double rate = recipients instanceof Number recipientCount && recipientCount.longValue() > 0
                        && submitted instanceof Number submittedCount
                        ? submittedCount.doubleValue() * 100d / recipientCount.doubleValue() : 0d;
                if (!turn.getRequestText().contains("미제출")) {
                    return serialize(Map.of("templateCode", "facts", "scope", evidence.scope(),
                            "text", visibleScope + "제출 " + submitted + "/" + recipients + "명 · "
                                    + String.format(java.util.Locale.ROOT, "%.1f", rate) + "%",
                            "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
                }
                return serialize(Map.of("templateCode", "facts", "scope", evidence.scope(),
                        "text", visibleScope + "제출 " + submitted + "/" + recipients + "명 · "
                                + String.format(java.util.Locale.ROOT, "%.1f", rate)
                                + "% · 미제출 " + String.join(", ", names),
                        "unsubmitted", unsubmitted, "asOf", evidence.asOf().toString(),
                        "evidenceId", evidence.evidenceId()));
            }
            if (!"success".equals(evidence.outcome())) {
                return serialize(Map.of("templateCode", "limited", "text", "요청한 데이터에 접근할 수 없습니다."));
            }
            Object count = evidence.data().get("count");
            if (count instanceof Number) {
                boolean partial = Boolean.TRUE.equals(evidence.data().get("hasMore"));
                String text = partial ? "확인된 범위에서 활성 학생은 " + count + "명입니다."
                        : "활성 학생은 " + count + "명입니다.";
                return serialize(Map.of("templateCode", "facts", "text", text,
                        "scope", evidence.scope(), "count", count, "hasMore", partial, "asOf", evidence.asOf().toString(),
                        "evidenceId", evidence.evidenceId()));
            }
            Object studentsData = evidence.data().get("students");
            if (studentsData instanceof List<?> rows) {
                List<String> names = rows.stream()
                        .filter(Map.class::isInstance)
                        .map(Map.class::cast)
                        .map(row -> row.get("studentName"))
                        .filter(String.class::isInstance)
                        .map(String.class::cast)
                        .toList();
                boolean hasMore = Boolean.TRUE.equals(evidence.data().get("hasMore"));
                boolean truncated = Boolean.TRUE.equals(evidence.data().get("truncated"));
                String suffix = hasMore ? " · 다음 페이지가 있습니다."
                        : truncated ? " · 안전 조회 한도에 도달해 목록 일부만 표시했습니다." : "";
                String text = String.join(", ", names) + suffix;
                return serialize(Map.of("templateCode", "facts", "text", text,
                        "scope", evidence.scope(), "items", rows,
                        "hasMore", hasMore,
                        "truncated", truncated,
                        "asOf", evidence.asOf().toString(),
                        "evidenceId", evidence.evidenceId()));
            }
            Object average = evidence.data().get("averageScore");
            if (average instanceof Number number) {
                Object resultCount = evidence.data().get("resultCount");
                Object distribution = evidence.data().getOrDefault("scoreDistribution", Map.of());
                String condition = evidence.scope().startsWith("official exam results below ")
                        ? evidence.scope().substring("official exam results below ".length()) + "점 미만 · " : "";
                String classLabel = String.valueOf(evidence.data().getOrDefault("classNames", ""));
                String summary = (classLabel.isBlank() ? "" : classLabel + " · ") + condition + "응시 " + resultCount + "명 · 평균 "
                        + String.format(java.util.Locale.ROOT, "%.2f", number.doubleValue()) + "점";
                if (distribution instanceof Map<?, ?> scores && !scores.isEmpty()) {
                    summary += "\n점수별 인원: " + scores.entrySet().stream()
                            .sorted(java.util.Comparator.comparingDouble(entry -> Double.parseDouble(entry.getKey().toString())))
                            .map(entry -> entry.getKey() + "점 " + entry.getValue() + "명")
                            .collect(java.util.stream.Collectors.joining(", "));
                }
                return serialize(Map.of("templateCode", "facts",
                        "text", summary,
                        "distribution", distribution,
                        "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
            }
            Object unsubmittedData = evidence.data().get("unsubmitted");
            if (unsubmittedData instanceof List<?> unsubmitted) {
                List<String> names = unsubmitted.stream().filter(Map.class::isInstance).map(Map.class::cast)
                        .map(student -> student.get("studentName"))
                        .filter(String.class::isInstance).map(String.class::cast).toList();
                Object recipients = evidence.data().get("recipientCount");
                Object submitted = evidence.data().get("submittedCount");
                double rate = recipients instanceof Number recipientCount && recipientCount.longValue() > 0
                        && submitted instanceof Number submittedCount
                        ? submittedCount.doubleValue() * 100d / recipientCount.doubleValue() : 0d;
                return serialize(Map.of("templateCode", "facts", "text",
                        "제출 " + submitted + "/" + recipients + "명 · " + String.format(java.util.Locale.ROOT, "%.1f", rate)
                                + "% · 미제출 " + String.join(", ", names),
                        "unsubmitted", unsubmitted, "asOf", evidence.asOf().toString(),
                        "evidenceId", evidence.evidenceId()));
            }
            Object scoreData = evidence.data().get("scores");
            if (scoreData instanceof List<?> scores) {
                List<String> lines = scores.stream().filter(Map.class::isInstance).map(Map.class::cast)
                        .map(score -> score.get("score") + "점" + (score.get("grade") == null ? "" : " · " + score.get("grade") + "등급"))
                        .toList();
                return serialize(Map.of("templateCode", "facts", "text", String.join(", ", lines),
                        "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
            }
            Object candidates = evidence.data().get("candidates");
            if (candidates instanceof List<?> rows) {
                List<String> labels = candidateDisplayLabels(rows);
                String text = labels.isEmpty() ? "요청한 대상을 찾았습니다." : String.join(", ", labels);
                return serialize(Map.of("templateCode", "facts", "text", text, "choices", rows,
                        "scope", evidence.scope(), "asOf", evidence.asOf().toString()));
            }
            return serialize(Map.of("templateCode", "facts", "text", "조회 결과를 확인했습니다.",
                    "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored assistant evidence is invalid", exception);
        }
    }

    private List<String> candidateDisplayLabels(List<?> candidates) {
        List<String> labels = new java.util.ArrayList<>();
        for (int index = 0; index < candidates.size(); index++) {
            if (!(candidates.get(index) instanceof Map<?, ?> candidate)) continue;
            Object classes = candidate.get("classNames");
            String discriminator = candidate.get("className") instanceof String name ? name
                    : classes instanceof List<?> names ? names.stream().map(String::valueOf)
                            .collect(java.util.stream.Collectors.joining(", ")) : "";
            labels.add((index + 1) + "번 " + candidate.get("name")
                    + (discriminator.isBlank() ? "" : " (" + discriminator + ")"));
        }
        return labels;
    }

    private List<EvidenceResponse> readEvidence(JsonNode json) {
        if (json == null || json.isNull() || json.isMissingNode()) {
            return new java.util.ArrayList<>();
        }
        if (json.isArray()) {
            List<EvidenceResponse> evidence = new java.util.ArrayList<>();
            json.forEach(item -> evidence.add(objectMapper.convertValue(item, EvidenceResponse.class)));
            return evidence;
        }
        return new java.util.ArrayList<>(List.of(objectMapper.convertValue(json, EvidenceResponse.class)));
    }

    private String summarizeEvidence(EvidenceResponse evidence) {
        String text = summarizeEvidenceBody(evidence);
        return List.of("success", "empty").contains(evidence.outcome()) ? text + asOfSuffix(evidence.asOf()) : text;
    }

    private String summarizeEvidenceBody(EvidenceResponse evidence) {
        if ("denied".equals(evidence.outcome())) {
            return "요청한 " + evidence.scope() + " 항목은 권한 범위 밖입니다.";
        }
        if ("retryable_failure".equals(evidence.outcome())) {
            return evidence.scope() + " 조회가 일부 또는 일시 실패했습니다.";
        }
        if ("not_found".equals(evidence.outcome())) {
            return evidence.scope() + "에서 일치하는 대상을 찾지 못했습니다.";
        }
        if ("empty".equals(evidence.outcome())) {
            return evidence.scope() + " 결과가 없습니다.";
        }
        Object count = evidence.data().get("count");
        if (count instanceof Number) {
            return "활성 학생 " + count + "명"
                    + ("partial".equals(evidence.completeness()) ? " · 확인된 범위의 인원이며 전체가 아닙니다." : "");
        }
        Object average = evidence.data().get("averageScore");
        if (average instanceof Number number) {
            return "시험 결과 응시 " + evidence.data().get("resultCount")
                    + "명 · 평균 " + String.format(java.util.Locale.ROOT, "%.2f", number.doubleValue()) + "점 · 분포 "
                    + evidence.data().getOrDefault("scoreDistribution", Map.of());
        }
        if (evidence.data().get("students") instanceof List<?> rows) {
            String names = rows.stream().filter(Map.class::isInstance).map(Map.class::cast)
                    .map(row -> String.valueOf(row.get("studentName")))
                    .collect(java.util.stream.Collectors.joining(", "));
            return "학생 목록: " + names + ("partial".equals(evidence.completeness())
                    ? " · 목록 일부입니다. 다음 페이지 또는 조회 범위를 확인해 주세요." : "");
        }
        Object recipients = evidence.data().get("recipientCount");
        if (recipients instanceof Number) {
            Object submitted = evidence.data().get("submittedCount");
            double rate = ((Number) submitted).doubleValue() * 100d / ((Number) recipients).doubleValue();
            return evidence.scope() + " 제출 " + submitted + "/" + recipients + "명 · "
                    + String.format(java.util.Locale.ROOT, "%.1f", rate) + "%";
        }
        return evidence.scope() + " 조회가 완료됐습니다.";
    }

    private JsonNode serialize(Map<String, Object> event) {
        return objectMapper.valueToTree(event);
    }

    private JsonNode serializeObject(Object value) {
        return objectMapper.valueToTree(value);
    }

    private Map<String, Object> context(JsonNode json) {
        if (json == null || json.isNull() || json.isMissingNode()) {
            return Map.of();
        }
        return objectMapper.convertValue(json, new TypeReference<Map<String, Object>>() {});
    }

    private Map<String, Object> modelContext(JsonNode json) {
        if (json==null || json.isNull()) return new java.util.HashMap<>();
        var projection = objectMapper.convertValue(json,LegacyAssistantModelContext.class);
        return objectMapper.convertValue(projection,new TypeReference<java.util.HashMap<String,Object>>() {});
    }

    private Object response(JsonNode json) {
        if (json == null || json.isNull() || json.isMissingNode()) {
            return null;
        }
        return objectMapper.convertValue(json, new TypeReference<Map<String, Object>>() {});
    }

    private Long evidenceClassId(AcademyAssistantTurn turn, String scope) {
        return readEvidence(turn.getEvidenceJson()).stream().filter(evidence -> scope.equals(evidence.scope()))
                .map(evidence -> evidence.data().get("classId")).filter(Number.class::isInstance)
                .map(Number.class::cast).map(Number::longValue).findFirst().orElse(null);
    }

    private TurnResponse restrictedTurnResponse(AcademyAssistantTurn turn) {
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(),
                turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false,
                Map.of("templateCode", "limited", "text", "현재 권한으로 이 답변을 조회할 수 없습니다."));
    }

    private TurnResponse duplicateTurnResponse(AcademyAssistantTurn turn, Long ownerId) {
        var visible = turnResponse(turn, ownerId);
        return new TurnResponse(visible.turnId(), visible.userMessageId(), visible.assistantMessageId(),
                visible.message(), visible.createdAt(), visible.status(), visible.generation(), true, visible.response());
    }

    private TurnResponse turnResponse(AcademyAssistantTurn turn, Long ownerId) {
        if (AcademyAssistantReportConfirmation.isReceipt(turn)) {
            String role = currentRole(ownerId);
            if (!"OWNER".equals(role) && !"MANAGER".equals(role)) return restrictedTurnResponse(turn);
        }
        Object stored = response(turn.getResponseJson());
        if (turn.getResponseJson()!=null && turn.getResponseJson().path("semanticVersion").asInt()==2) {
            if (!semanticExecution.canView(turn,ownerId)) return restrictedTurnResponse(turn);
            return new TurnResponse(turn.getId(),turn.getUserMessageId(),turn.getAssistantMessageId(),turn.getRequestText(),
                    turn.getCreatedAt(),turn.getStatus(),turn.getGeneration(),false,stored);
        }
        if (turn.getOrigin() != AcademyAssistantTurn.Origin.USER || !"INSTRUCTOR".equals(currentRole(ownerId)) || !(stored instanceof Map<?, ?> response)) {
            return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false, stored);
        }
        if ("authorized active students".equals(response.get("scope"))) {
            Set<Long> allowedIds = instructorStudents(ownerId).students().stream()
                    .map(StudentService.AssistantStudentData::id)
                    .collect(java.util.stream.Collectors.toSet());
            Object rawMappings = context(turn.getConversation().getContextJson()).get("candidateMappings");
            Set<String> allowedHandles = rawMappings instanceof List<?> mappings
                    ? mappings.stream().filter(Map.class::isInstance).map(Map.class::cast)
                    .filter(mapping -> mapping.get("resourceId") instanceof Number id
                            && allowedIds.contains(id.longValue()))
                    .map(mapping -> String.valueOf(mapping.get("handle")))
                    .collect(java.util.stream.Collectors.toSet()) : Set.of();
            Object rawChoices = response.get("choices");
            List<?> choices = rawChoices instanceof List<?> list ? list : List.of();
            List<?> permitted = choices.stream().filter(Map.class::isInstance).map(Map.class::cast)
                    .filter(candidate -> allowedHandles.contains(String.valueOf(candidate.get("handle"))))
                    .toList();
            List<String> names = permitted.stream().map(Map.class::cast)
                    .map(candidate -> candidate.get("name")).filter(String.class::isInstance)
                    .map(String.class::cast).toList();
            return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false,
                    Map.of("templateCode", "clarification", "scope", response.get("scope"),
                            "choices", permitted, "text", textWithStoredAsOf(String.join(", ", names), response)));
        }
        if (response.get("scope") instanceof String scope && scope.startsWith("current members of ")) {
            Long classId = evidenceClassId(turn, scope);
            if (classId == null || !instructorClassIds(ownerId).contains(classId)) {
                return restrictedTurnResponse(turn);
            }
            Set<Long> allowedIds = instructorStudents(ownerId).students().stream()
                    .map(StudentService.AssistantStudentData::id)
                    .collect(java.util.stream.Collectors.toSet());
            Object rawItems = response.get("items");
            List<?> items = rawItems instanceof List<?> list ? list : List.of();
            List<?> permitted = items.stream().filter(Map.class::isInstance).map(Map.class::cast)
                    .filter(item -> item.get("id") instanceof Number id && allowedIds.contains(id.longValue()))
                    .toList();
            List<String> names = permitted.stream().map(Map.class::cast)
                    .map(item -> item.get("studentName")).filter(String.class::isInstance)
                    .map(String.class::cast).toList();
            return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false,
                    Map.of("templateCode", "facts", "scope", scope, "items", permitted,
                            "text", textWithStoredAsOf(String.join(", ", names), response),
                            "hasMore", Boolean.TRUE.equals(response.get("hasMore")),
                            "truncated", Boolean.TRUE.equals(response.get("truncated"))));
        }
        if (!"students in assigned active classes".equals(response.get("scope"))) {
            if (!"assignment recipient roster".equals(response.get("scope"))) {
                return restrictedTurnResponse(turn);
            }
            var proofs=readEvidence(turn.getEvidenceJson());
            if (proofs.isEmpty() || proofs.stream().anyMatch(item -> item==null || item.data()==null
                    || !"assignment recipient roster".equals(item.scope()))) return restrictedTurnResponse(turn);
            Set<Long> currentClassIds=Set.copyOf(instructorClassIds(ownerId));
            if (proofs.stream().anyMatch(item -> !(item.data().get("classId") instanceof Number classId)
                    || !currentClassIds.contains(classId.longValue())
                    || !Boolean.TRUE.equals(item.data().get("instructorScope")))) return restrictedTurnResponse(turn);
            Set<Long> currentIds = instructorStudents(ownerId).students().stream().map(StudentService.AssistantStudentData::id)
                    .collect(java.util.stream.Collectors.toSet());
            if (proofs.stream().anyMatch(item -> !(item.data().get("visibilityStudentIds") instanceof List<?> ids)
                    || ids.stream().anyMatch(id -> !(id instanceof Number number) || !currentIds.contains(number.longValue())))) return restrictedTurnResponse(turn);
            return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false, stored);
        }
        AssistantStudentScope currentScope = instructorStudents(ownerId);
        if (response.get("count") instanceof Number) {
            long count = currentScope.students().size();
            return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false,
                    Map.of("templateCode", "facts", "scope", response.get("scope"), "count", count,
                            "text", "활성 수강생은 " + count + "명입니다." + asOfSuffix(Instant.now())));
        }
        Object storedItems = response.get("items");
        if (!(storedItems instanceof List<?> items)) {
            return restrictedTurnResponse(turn);
        }
        java.util.Set<Long> allowedIds = currentScope.students().stream()
                .map(StudentService.AssistantStudentData::id)
                .collect(java.util.stream.Collectors.toSet());
        List<?> permitted = items.stream()
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .filter(item -> item.get("id") instanceof Number id && allowedIds.contains(id.longValue()))
                .toList();
        List<String> names = permitted.stream().map(Map.class::cast)
                .map(item -> item.get("studentName"))
                .filter(String.class::isInstance).map(String.class::cast).toList();
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false,
                Map.of("templateCode", "facts", "scope", response.get("scope"),
                        "items", permitted, "text", textWithStoredAsOf(String.join(", ", names), response)));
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
                               boolean duplicate, Object response) {}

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

    private record AssistantStudentScope(List<StudentService.AssistantStudentData> students,
                                         boolean complete) {}

    private record CandidateProjection(List<Map<String, Object>> choices,
                                       List<Map<String, Object>> mappings) {}

    public record CompletionRequest(int generation, String attemptToken, String completionId,
                                    String outcome, List<String> evidenceIds, String templateCode,
                                    String message) {}

    public record CompletionResponse(String status, Long turnId, String turnStatus) {}
}
