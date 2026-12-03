package com.lumie.ai.application.service;

import static com.lumie.ai.application.service.ChatbotTurnProjection.restrictedTurnResponse;
import static com.lumie.ai.application.service.LegacyChatbotEvidenceRenderer.asOfSuffix;
import static com.lumie.ai.application.service.LegacyChatbotEvidenceRenderer.textWithStoredAsOf;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.response.LegacyChatbotModelContext;
import com.lumie.ai.application.service.ChatbotTurnService.EvidenceResponse;
import com.lumie.ai.application.service.ChatbotTurnService.ReadRequest;
import com.lumie.ai.application.service.ChatbotTurnService.TurnResponse;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamService;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Compatibility for the retained v1 protocol and stored v1 answers. */
@Component
@Slf4j
@RequiredArgsConstructor
class LegacyChatbotSupport {

    private final ObjectMapper objectMapper;
    private final LegacyChatbotEvidenceRenderer evidenceRenderer;
    private final StudentService students;
    private final StaffService staffService;
    private final ClassService classService;
    private final ExamService examService;
    private final AssignmentService assignmentService;

    EvidenceResponse read(ChatbotTurn turn, ReadRequest request, String role) {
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
        log.info("Chatbot read dispatch tenantSlug={} turnId={} operation={} role={}",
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
                ChatbotStudentScope scope = instructorStudents(turn.getOwnerId());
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
                ChatbotStudentScope scope = instructorStudents(turn.getOwnerId());
                int start = Math.min(page * 50, scope.students().size());
                int end = Math.min(start + 50, scope.students().size());
                response = new EvidenceResponse(request.lookupId(), "success",
                        scope.complete() ? "complete" : "partial", "students in assigned active classes",
                        Instant.now(), Map.of("students", scope.students().subList(start, end),
                        "totalCount", scope.students().size(), "page", page, "size", 50,
                        "hasMore", !scope.complete() || end < scope.students().size()));
            } else if (List.of("OWNER", "MANAGER").contains(role)) {
                StudentService.ChatbotStudentListData result = students.listActiveStudents(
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
                List<Map<String, Object>> matches = searchChatbotStudents(
                        role, turn.getOwnerId(), stringArgument(arguments, "query"));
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
                var matches = examService.searchChatbotExams(TenantContextHolder.getRequiredTenant(),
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
                    var exams = examService.searchChatbotExams(TenantContextHolder.getRequiredTenant(),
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
                            var scores = examService.getChatbotStudentScores(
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
                    List<ExamService.ChatbotExamData> matches = examService.searchChatbotExams(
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
                        ExamService.ChatbotExamData match = matches.getFirst();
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
                        var statistics = examService.getChatbotExamStatistics(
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
                            statistics = new ExamService.ChatbotExamStatisticsData(grades.size(), average, distribution, statistics.asOf());
                        }
                        Object scoreBelow = arguments.get("scoreBelow");
                        if (scoreBelow instanceof Number threshold) {
                            int upper = threshold.intValue();
                            if (upper < 0 || upper > 10000 || threshold.doubleValue() != upper) {
                                throw new AiException(AiErrorCode.CHATBOT_REQUEST_INVALID, "유효한 점수 범위를 입력해 주세요.");
                            }
                            var distribution = new java.util.TreeMap<Integer, Long>();
                            statistics.scoreDistribution().forEach((score, count) -> {
                                if (score < upper) distribution.put(score, count);
                            });
                            long count = distribution.values().stream().mapToLong(Long::longValue).sum();
                            double total = distribution.entrySet().stream()
                                    .mapToDouble(entry -> (double) entry.getKey() * entry.getValue()).sum();
                            statistics = new ExamService.ChatbotExamStatisticsData(count,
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
                var matches = assignmentService.searchChatbotAssignments(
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
                    List<AssignmentService.ChatbotAssignmentData> matches = assignmentService.searchChatbotAssignments(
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
                        AssignmentService.ChatbotAssignmentData match = matches.getFirst();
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
                            ? assignmentService.getChatbotSubmissionStats(TenantContextHolder.getRequiredTenant(), assignmentId,
                                    visibleStudents.students().stream().map(StudentService.ChatbotStudentData::id).toList())
                            : assignmentService.getChatbotSubmissionStats(TenantContextHolder.getRequiredTenant(), assignmentId);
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
        turn.replaceEvidence(objectMapper.valueToTree(evidence.size() == 1 ? response : evidence));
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

    boolean candidateHandleExists(JsonNode contextJson, String handle) {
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

    void rememberUserSelection(ChatbotConversation conversation, String handle) {
        Map<String, Object> current = new java.util.HashMap<>(context(conversation.getContextJson()));
        Object rawMappings = current.get("candidateMappings");
        if (!(rawMappings instanceof List<?> mappings)) {
            throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT);
        }
        Map<?, ?> candidate = mappings.stream().filter(Map.class::isInstance).map(Map.class::cast)
                .filter(item -> handle.equals(String.valueOf(item.get("handle"))))
                .findFirst().orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT));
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

    private boolean hasNewNamedTarget(ChatbotTurn turn, Map<String, Object> arguments, String nameKey) {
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
        List<StudentService.ChatbotStudentData> allMembers = students.getStudentsByIds(slug, studentIds).students().stream()
                .filter(StudentService.StudentData::isActive)
                .map(student -> new StudentService.ChatbotStudentData(student.id(), student.studentName(), true))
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
                .orElseThrow(() -> new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED));
        List<Long> ids = new java.util.ArrayList<>();
        for (int page = 0; page < 20; page++) {
            ClassService.ClassListData classes = classService.getClassesByTeacher(slug, staffId, page, 50);
            ids.addAll(classes.classes().stream().map(ClassService.ClassData::id).toList());
            if ((page + 1) * (long) classes.size() >= classes.totalCount()) {
                return List.copyOf(ids);
            }
        }
        throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED, "담당 반이 조회 한도를 초과했습니다.");
    }

    private ChatbotStudentScope instructorStudents(Long ownerId) {
        String slug = TenantContextHolder.getRequiredTenant();
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        var staffId = staffService.findActiveStaffIdByUserId(slug, ownerId)
                .orElseThrow(() -> new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED));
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
        List<StudentService.ChatbotStudentData> visible = result.students().stream()
                .filter(StudentService.StudentData::isActive)
                .map(student -> new StudentService.ChatbotStudentData(
                        student.id(), student.studentName(), student.isActive()))
                .sorted(java.util.Comparator.comparing(StudentService.ChatbotStudentData::id))
                .toList();
        return new ChatbotStudentScope(visible, complete);
    }

    private List<Map<String, Object>> searchChatbotStudents(String role, Long ownerId, String keyword) {
        String slug = TenantContextHolder.getRequiredTenant();
        List<Long> userIds = students.searchUserIds(slug, keyword);
        List<StudentService.StudentData> found = students.getStudentsByUserIds(slug, userIds).students().stream()
                .filter(StudentService.StudentData::isActive).toList();
        List<Long> allowedClassIds = "INSTRUCTOR".equals(role)
                ? instructorClassIds(ownerId) : null;
        Set<Long> allowed = allowedClassIds == null ? Set.of()
                : new java.util.HashSet<>(instructorStudents(ownerId).students().stream()
                        .map(StudentService.ChatbotStudentData::id).toList());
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

    EvidenceResponse deniedEvidence(String lookupId) {
        return new EvidenceResponse(lookupId, "denied", "not_applicable", "access denied", Instant.now(), Map.of());
    }

    JsonNode renderStoredEvidence(ChatbotTurn turn, String templateCode, String message) {
        return evidenceRenderer.renderStoredEvidence(turn, templateCode, message);
    }

    List<EvidenceResponse> readEvidence(JsonNode json) {
        return evidenceRenderer.readEvidence(json);
    }

    private JsonNode serialize(Map<String, Object> event) {
        return objectMapper.valueToTree(event);
    }

    private Map<String, Object> context(JsonNode json) {
        if (json == null || json.isNull() || json.isMissingNode()) {
            return Map.of();
        }
        return objectMapper.convertValue(json, new TypeReference<Map<String, Object>>() {});
    }

    Map<String, Object> modelContext(JsonNode json) {
        if (json==null || json.isNull()) return new java.util.HashMap<>();
        var projection = objectMapper.convertValue(json,LegacyChatbotModelContext.class);
        return objectMapper.convertValue(projection,new TypeReference<java.util.HashMap<String,Object>>() {});
    }

    private Long evidenceClassId(ChatbotTurn turn, String scope) {
        return readEvidence(turn.getEvidenceJson()).stream().filter(evidence -> scope.equals(evidence.scope()))
                .map(evidence -> evidence.data().get("classId")).filter(Number.class::isInstance)
                .map(Number.class::cast).map(Number::longValue).findFirst().orElse(null);
    }

    TurnResponse history(ChatbotTurn turn, Long ownerId, String role, JsonNode stored) {
        if (turn.getOrigin() != ChatbotTurn.Origin.USER || !"INSTRUCTOR".equals(role) || stored == null) {
            return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false, stored);
        }
        var response = context(stored);
        if ("authorized active students".equals(response.get("scope"))) {
            Set<Long> allowedIds = instructorStudents(ownerId).students().stream()
                    .map(StudentService.ChatbotStudentData::id)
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
                    objectMapper.valueToTree(Map.of("templateCode", "clarification", "scope", response.get("scope"),
                            "choices", permitted, "text", textWithStoredAsOf(String.join(", ", names), response))));
        }
        if (response.get("scope") instanceof String scope && scope.startsWith("current members of ")) {
            Long classId = evidenceClassId(turn, scope);
            if (classId == null || !instructorClassIds(ownerId).contains(classId)) {
                return restrictedTurnResponse(turn);
            }
            Set<Long> allowedIds = instructorStudents(ownerId).students().stream()
                    .map(StudentService.ChatbotStudentData::id)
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
                    objectMapper.valueToTree(Map.of("templateCode", "facts", "scope", scope, "items", permitted,
                            "text", textWithStoredAsOf(String.join(", ", names), response),
                            "hasMore", Boolean.TRUE.equals(response.get("hasMore")),
                            "truncated", Boolean.TRUE.equals(response.get("truncated")))));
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
            Set<Long> currentIds = instructorStudents(ownerId).students().stream().map(StudentService.ChatbotStudentData::id)
                    .collect(java.util.stream.Collectors.toSet());
            if (proofs.stream().anyMatch(item -> !(item.data().get("visibilityStudentIds") instanceof List<?> ids)
                    || ids.stream().anyMatch(id -> !(id instanceof Number number) || !currentIds.contains(number.longValue())))) return restrictedTurnResponse(turn);
            return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false, stored);
        }
        ChatbotStudentScope currentScope = instructorStudents(ownerId);
        if (response.get("count") instanceof Number) {
            long count = currentScope.students().size();
            return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(), turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false,
                    objectMapper.valueToTree(Map.of("templateCode", "facts", "scope", response.get("scope"), "count", count,
                            "text", "활성 수강생은 " + count + "명입니다." + asOfSuffix(Instant.now()))));
        }
        Object storedItems = response.get("items");
        if (!(storedItems instanceof List<?> items)) {
            return restrictedTurnResponse(turn);
        }
        java.util.Set<Long> allowedIds = currentScope.students().stream()
                .map(StudentService.ChatbotStudentData::id)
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
                objectMapper.valueToTree(Map.of("templateCode", "facts", "scope", response.get("scope"),
                        "items", permitted, "text", textWithStoredAsOf(String.join(", ", names), response))));
    }

    private record ChatbotStudentScope(List<StudentService.ChatbotStudentData> students,
                                         boolean complete) {}

    private record CandidateProjection(List<Map<String, Object>> choices,
                                       List<Map<String, Object>> mappings) {}

}
