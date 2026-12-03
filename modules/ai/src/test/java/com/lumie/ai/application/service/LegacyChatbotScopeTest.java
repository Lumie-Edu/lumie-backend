package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.service.ChatbotTurnService.EvidenceResponse;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.ClassData;
import com.lumie.classroom.api.ClassService.ClassListData;
import com.lumie.classroom.api.ClassService.EnrolledClassData;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamService;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.ChatbotStudentData;
import com.lumie.student.api.StudentService.ChatbotStudentListData;
import com.lumie.student.api.StudentService.StudentData;
import com.lumie.student.api.StudentService.StudentListData;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LegacyChatbotScopeTest {
    private static final String TENANT = "legacy-test";
    private static final long TENANT_ID = 7L;
    private static final long OWNER = 41L;
    private static final long STAFF = 51L;
    private static final String INSTRUCTOR = "INSTRUCTOR";
    private static final ClassData A = new ClassData(11L, "A반", TENANT_ID, STAFF, null, null);
    private static final ClassData B = new ClassData(12L, "B반", TENANT_ID, 52L, null, null);
    private static final StudentData ACTIVE = student(21L, "재원 학생", true);
    private static final StudentData WITHDRAWN = student(22L, "퇴원 학생", false);
    private static final StudentData OUTSIDE = student(23L, "다른 반 학생", true);

    private final StudentService students = mock(StudentService.class);
    private final StaffService staff = mock(StaffService.class);
    private final ClassService classes = mock(ClassService.class);
    private final ExamService exams = mock(ExamService.class);
    private final AssignmentService assignments = mock(AssignmentService.class);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final LegacyChatbotSupport legacy = new LegacyChatbotSupport(mapper, new LegacyChatbotEvidenceRenderer(mapper), students, staff, classes, exams, assignments);
    private final Instant now = Instant.parse("2026-12-02T00:00:00Z");

    @BeforeEach
    void setTenant() {
        TenantContextHolder.setTenant(TENANT);
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void instructorsSeeOnlyAssignedActiveStudentsAndOnlyTheirClassDisambiguators() {
        seedInstructor();
        when(students.searchUserIds(TENANT, "학생")).thenReturn(List.of(121L, 122L, 123L));
        when(students.getStudentsByUserIds(TENANT, List.of(121L, 122L, 123L)))
                .thenReturn(studentList(List.of(ACTIVE, WITHDRAWN, OUTSIDE)));
        when(classes.getEnrolledClassesForStudents(TENANT, List.of(21L))).thenReturn(
                List.of(new EnrolledClassData(11L, "A반", 21L), new EnrolledClassData(12L, "B반", 21L)));

        var subject = turn("학생 찾아 줘");
        var resolved = read(subject, "resolve_student", Map.of("query", "학생"), "identity-1", INSTRUCTOR);
        assertThat(resolved.outcome()).isEqualTo("success");
        var publicContext = mapper.valueToTree(legacy.modelContext(subject.getConversation().getContextJson()));
        assertThat(publicContext.path("candidates").get(0).path("classNames").toString()).isEqualTo("[\"A반\"]");
        assertThat(publicContext.toString()).doesNotContain("candidateMappings", OUTSIDE.studentName(), WITHDRAWN.studentName());

        var count = read(turn("재원생 수"), "active_student_count", Map.of(), "count-1", INSTRUCTOR);
        assertThat(count.data()).containsEntry("count", 1).containsEntry("hasMore", false);
        var list = read(turn("재원생 명단"), "active_student_list", Map.of(), "list-1", INSTRUCTOR);
        assertThat(list.data()).containsEntry("students", List.of(new ChatbotStudentData(21L, ACTIVE.studentName(), true)));
        var forbidden = read(turn("시험 찾아 줘"), "resolve_exam", Map.of("query", "기말"), "exam-1", INSTRUCTOR);
        assertThat(forbidden.outcome()).isEqualTo("denied");
        verifyNoInteractions(exams, assignments);
    }

    @Test
    void missingStaffLinkAndUnboundedAssignedClassesDoNotAuthorizeLookup() {
        assertThatThrownBy(() -> read(turn("재원생 명단"), "active_student_list", Map.of(), "list-1", INSTRUCTOR))
                .isInstanceOf(AiException.class);
        verifyNoInteractions(classes, students);

        when(staff.findActiveStaffIdByUserId(TENANT, OWNER)).thenReturn(Optional.of(STAFF));
        when(classes.getClassesByTeacher(eq(TENANT), eq(STAFF), anyInt(), eq(50)))
                .thenReturn(new ClassListData(List.of(), 1001, 0, 50));
        when(students.getStudentsByIds(TENANT, List.of())).thenReturn(studentList(List.of()));
        var capped = read(turn("재원생 수"), "active_student_count", Map.of(), "count-1", INSTRUCTOR);
        assertThat(capped.completeness()).isEqualTo("partial");
        assertThat(capped.data()).containsEntry("hasMore", true);
        assertThatThrownBy(() -> read(turn("반 명단"), "class_members", Map.of("query", "A반"), "members-1", INSTRUCTOR))
                .isInstanceOf(AiException.class);
    }

    @Test
    void ownerPaginationCannotAdvancePastTheSupportedFinalPage() {
        var row = new ChatbotStudentData(21L, ACTIVE.studentName(), true);
        when(students.listActiveStudents(TENANT, 2, 50)).thenReturn(
                new ChatbotStudentListData(List.of(row), 200, 2, 50, true));
        when(students.listActiveStudents(TENANT, 3, 50)).thenReturn(
                new ChatbotStudentListData(List.of(row), 210, 3, 50, true));
        var subject = turn("재원생 다음 페이지");
        var second = read(subject, "active_student_list", Map.of("filters", Map.of("page", 2)), "page-2", "OWNER");
        assertThat(second.data()).containsEntry("hasMore", true).containsEntry("truncated", false);
        assertThat(subject.getConversation().getContextJson().path("nextPage").asInt()).isEqualTo(3);
        var last = read(subject, "active_student_list", Map.of("page", 3), "page-3", "OWNER");
        assertThat(last.data()).containsEntry("hasMore", false).containsEntry("truncated", true);
        assertThat(subject.getConversation().getContextJson().has("nextPage")).isFalse();
        var replay = read(subject, "active_student_list", Map.of("page", 7), "page-2", "OWNER");
        assertThat(replay.evidenceId()).isEqualTo(second.evidenceId());
        assertThat(replay.data()).containsEntry("page", 2);
        var denied = read(subject, "active_student_list", Map.of("page", 7), "outside-budget", "OWNER");
        assertThat(denied.outcome()).isEqualTo("denied");
    }

    @Test
    void readAndHistoryReuseOnlyAStillAssignedClassAndFilterRemovedStudents() {
        seedInstructor();
        when(classes.getClass(TENANT, 11L)).thenReturn(Optional.of(A));
        var subject = turn("A반 수강생 명단");
        subject.getConversation().updateContext(mapper.valueToTree(Map.of("selectedClassId", 11L)));
        var evidence = read(subject, "class_members", Map.of(), "members-1", INSTRUCTOR);
        assertThat(evidence.scope()).isEqualTo("current members of A반");
        var stored = mapper.valueToTree(Map.of("scope", evidence.scope(), "items", List.of(
                Map.of("id", 21L, "studentName", ACTIVE.studentName()),
                Map.of("id", 23L, "studentName", OUTSIDE.studentName()))));
        var result = legacy.history(subject, OWNER, INSTRUCTOR, stored).response();
        assertThat(result.path("items").size()).isOne();
        assertThat(result.path("text").asText()).contains(ACTIVE.studentName()).doesNotContain(OUTSIDE.studentName());

        when(classes.getClassesByTeacher(TENANT, STAFF, 0, 50)).thenReturn(
                new ClassListData(List.of(B), 1, 0, 50));
        assertThat(legacy.history(subject, OWNER, INSTRUCTOR, stored).response().path("templateCode").asText())
                .isEqualTo("limited");
        assertThat(legacy.history(subject, OWNER, "OWNER", stored).response()).isEqualTo(stored);
    }

    @Test
    void classCountDeduplicatesActiveStudentsAcrossTheNamedClasses() {
        when(classes.getAllClasses(TENANT, 0, 50)).thenReturn(new ClassListData(List.of(A, B), 2, 0, 50));
        when(classes.getClass(TENANT, 11L)).thenReturn(Optional.of(A));
        when(classes.getClass(TENANT, 12L)).thenReturn(Optional.of(B));
        when(classes.getEnrolledStudentIds(TENANT, TENANT_ID, 11L)).thenReturn(List.of(21L, 22L));
        when(classes.getEnrolledStudentIds(TENANT, TENANT_ID, 12L)).thenReturn(List.of(21L));
        when(students.getStudentsByIds(eq(TENANT), org.mockito.ArgumentMatchers.argThat(
                ids -> ids.size() == 2 && ids.containsAll(List.of(21L, 22L)))))
                .thenReturn(studentList(List.of(ACTIVE, WITHDRAWN)));
        var count = read(turn("A반과 B반에 등록된 학생 수"), "distinct_class_member_count",
                Map.of(), "count-1", "OWNER");
        assertThat(count.data()).containsEntry("count", 1).containsEntry("classCount", 2);
        var absent = read(turn("C반 학생 수"), "distinct_class_member_count",
                Map.of("classNames", "C반"), "count-2", "OWNER");
        assertThat(absent.outcome()).isEqualTo("not_found");
    }

    @Test
    void selectedClassCanReturnPartialAtThePageCapWithoutInventingMorePages() {
        seedInstructor();
        when(classes.getClass(TENANT, 11L)).thenReturn(Optional.of(A));
        var roster = LongStream.rangeClosed(100, 300).mapToObj(id -> student(id, "학생 " + id, true)).toList();
        var ids = roster.stream().map(StudentData::id).toList();
        when(classes.getEnrolledStudentIds(TENANT, TENANT_ID, 11L)).thenReturn(ids);
        when(students.getStudentsByIds(TENANT, ids)).thenReturn(studentList(roster));
        for (int page : List.of(0, 3)) {
            var subject = turn("A반 수강생 명단");
            subject.getConversation().updateContext(mapper.valueToTree(Map.of("selectedClassId", "11")));
            var pageResult = read(subject, "class_members", Map.of("page", page), "members-1", INSTRUCTOR);
            assertThat(pageResult.data()).containsEntry("totalCount", 201).containsEntry("hasMore", page == 0)
                    .containsEntry("truncated", page == 3);
            assertThat((List<?>) pageResult.data().get("students")).hasSize(50);
        }
    }

    @Test
    void assignmentHistoryRequiresProofOfTheCurrentInstructorClassAndAllVisibleRecipients() {
        seedInstructor();
        var subject = turn("미제출 학생은?");
        String scope = "assignment recipient roster";
        JsonNode stored = mapper.valueToTree(Map.of("scope", scope, "text", ACTIVE.studentName()));
        assertRestricted(subject, stored);

        storeProof(subject, "official exam results", Map.of("classId", 11L));
        assertRestricted(subject, stored);

        storeProof(subject, scope, Map.of("instructorScope", true, "visibilityStudentIds", List.of(21L)));
        assertRestricted(subject, stored);
        storeProof(subject, scope, Map.of("classId", 12L, "instructorScope", true, "visibilityStudentIds", List.of(21L)));
        assertRestricted(subject, stored);
        storeProof(subject, scope, Map.of("classId", 11L, "instructorScope", false, "visibilityStudentIds", List.of(21L)));
        assertRestricted(subject, stored);
        storeProof(subject, scope, Map.of("classId", 11L, "instructorScope", true));
        assertRestricted(subject, stored);
        storeProof(subject, scope, Map.of("classId", 11L, "instructorScope", true, "visibilityStudentIds", List.of(21L, 23L)));
        assertRestricted(subject, stored);

        storeProof(subject, scope, Map.of("classId", 11L, "instructorScope", true, "visibilityStudentIds", List.of(21L)));
        assertThat(legacy.history(subject, OWNER, INSTRUCTOR, stored).response()).isEqualTo(stored);
        when(students.getStudentsByIds(TENANT, List.of(21L, 22L))).thenReturn(studentList(List.of(WITHDRAWN)));
        assertRestricted(subject, stored);
    }

    @Test
    void expiredCandidateMappingsAndFormerClassmatesCannotReappearInHistory() {
        seedInstructor();
        var subject = turn("동명이인 학생 찾아 줘");
        subject.getConversation().updateContext(mapper.valueToTree(Map.of("candidateMappings", List.of(
                Map.of("resourceId", 21L, "handle", "current"),
                Map.of("resourceId", 22L, "handle", "withdrawn"),
                Map.of("resourceId", 23L, "handle", "outside")))));
        JsonNode stored = mapper.valueToTree(Map.of(
                "scope", "authorized active students", "asOf", now.toString(),
                "choices", List.of(Map.of("handle", "current", "name", ACTIVE.studentName()),
                        Map.of("handle", "withdrawn", "name", WITHDRAWN.studentName()),
                        Map.of("handle", "outside", "name", OUTSIDE.studentName()),
                        Map.of("handle", "replaced-candidate", "name", "이전 후보"))));
        JsonNode result = legacy.history(subject, OWNER, INSTRUCTOR, stored).response();
        assertThat(result.path("choices").size()).isOne();
        assertThat(result.path("choices").get(0).path("handle").asText()).isEqualTo("current");
        assertThat(result.path("text").asText()).contains(ACTIVE.studentName(), "KST")
                .doesNotContain(WITHDRAWN.studentName(), OUTSIDE.studentName(), "이전 후보");

        subject.getConversation().updateContext(mapper.createObjectNode());
        assertThat(legacy.history(subject, OWNER, INSTRUCTOR, stored).response().path("choices").isEmpty()).isTrue();
    }

    @Test
    void oldCountAndRosterAreReauthorizedAgainstCurrentEnrollment() {
        seedInstructor();
        var subject = turn("담당 학생은?");
        String scope = "students in assigned active classes";
        JsonNode count = mapper.valueToTree(Map.of("scope", scope, "count", 3));
        var recounted = legacy.history(subject, OWNER, INSTRUCTOR, count).response();
        assertThat(recounted.path("count").asInt()).isOne();

        JsonNode roster = mapper.valueToTree(Map.of("scope", scope, "items", List.of(
                Map.of("id", 21L, "studentName", ACTIVE.studentName()),
                Map.of("id", 22L, "studentName", WITHDRAWN.studentName()),
                Map.of("id", 23L, "studentName", OUTSIDE.studentName()))));
        var filtered = legacy.history(subject, OWNER, INSTRUCTOR, roster).response();
        assertThat(filtered.path("items").size()).isOne();
        assertThat(filtered.path("text").asText()).isEqualTo(ACTIVE.studentName());
        assertRestricted(subject, mapper.valueToTree(Map.of("scope", scope, "text", "재검증할 원본 행이 없음")));
        assertRestricted(subject, mapper.valueToTree(Map.of("scope", "official exam results", "count", 3)));
    }

    @Test
    void studentScoresRequireAnActiveSelectedStudentAndTheCurrentExam() {
        String operation = "student_exam_scores";
        var saved = Map.<String, Object>of("selectedStudentId", 21L, "selectedExamId", 31L, "selectedExamName", "이전 시험");
        var first = turn("학생 성적");
        first.getConversation().updateContext(mapper.valueToTree(saved));
        when(students.getStudent(TENANT, 21L)).thenReturn(Optional.of(
                student(21L, ACTIVE.studentName(), false)), Optional.of(ACTIVE));
        assertThat(read(first, operation, Map.of(), "inactive", "OWNER").outcome()).isEqualTo("not_found");
        verifyNoInteractions(exams);

        var exam = new ExamService.ChatbotExamData(32L, "새 시험", "GRADED", null, null, null);
        when(exams.searchChatbotExams(TENANT, "새 시험")).thenReturn(List.of(exam));
        var second = turn("새 시험의 학생 성적");
        second.getConversation().updateContext(mapper.valueToTree(saved));
        when(exams.getChatbotStudentScores(TENANT, 32L, 21L)).thenReturn(List.of());
        assertThat(read(second, operation, Map.of("query", "새 시험"), "empty", "OWNER").outcome()).isEqualTo("empty");
        verify(exams, never()).getChatbotStudentScores(TENANT, 31L, 21L);

        var score = new ExamService.ChatbotStudentScoreData(21L, 82, 2, null, "새 시험", now.toString());
        when(exams.getChatbotStudentScores(TENANT, 32L, 21L)).thenReturn(List.of(score));
        var result = read(second, operation, Map.of("query", "새 시험"), "official-score", "OWNER");
        assertThat(result.outcome()).isEqualTo("success");
        assertThat(result.data()).containsEntry("scores", List.of(score));
    }

    @Test
    void scoresDoNotReadWhenTheExamIsAmbiguousOrNoStudentWasConfirmed() {
        var a = new ExamService.ChatbotExamData(31L, "동일 이름", "GRADED", null, null, null);
        var b = new ExamService.ChatbotExamData(32L, "동일 이름", "GRADED", null, null, null);
        when(exams.searchChatbotExams(TENANT, "동일 이름")).thenReturn(List.of(a, b), List.of(a));
        var arguments = Map.<String, Object>of("query", "동일 이름");
        String operation = "student_exam_scores";
        var ambiguous = read(turn("동일 이름 시험 점수"), operation, arguments, "ambiguous", "MANAGER");
        assertThat(ambiguous.outcome()).isEqualTo("ambiguous");
        assertThat((List<?>) ambiguous.data().get("candidates")).hasSize(2);
        assertThat(read(turn("동일 이름 시험 점수"), operation, arguments, "student-required", "MANAGER").outcome())
                .isEqualTo("denied");
        assertThat(read(turn("없는 시험 점수"), operation, Map.of("query", "없는 시험"), "missing", "OWNER").outcome())
                .isEqualTo("not_found");
        assertThat(read(turn("시험 점수"), operation, arguments, "role-denied", INSTRUCTOR).outcome()).isEqualTo("denied");
        verifyNoInteractions(students);
        verify(exams, never())
                .getChatbotStudentScores(anyString(), anyLong(), anyLong());
    }

    @Test
    void selectedAssignmentCannotRetainAccessAfterTheClassIsReassigned() {
        seedInstructor();
        var subject = turn("담당 반 미제출 학생");
        subject.getConversation().updateContext(mapper.valueToTree(Map.of(
                "selectedAssignmentId", 31L, "selectedAssignmentClassId", 11L, "selectedAssignmentName", "독해")));
        when(assignments.getAssignment(TENANT, 31L)).thenReturn(Optional.of(
                new AssignmentService.AssignmentData(31L, "독해", "ACTIVE", null, null)));
        when(assignments.getChatbotSubmissionStats(TENANT, 31L, List.of(21L)))
                .thenReturn(new AssignmentService.ChatbotAssignmentStatsData(1, 0, List.of(21L), List.of(21L)));
        when(students.getStudentsByIds(TENANT, List.of(21L))).thenReturn(studentList(List.of(ACTIVE)));

        var current = read(subject, "assignment_submission_statistics", Map.of(), "current", INSTRUCTOR);
        assertThat(current.outcome()).isEqualTo("success");
        assertThat(current.data()).containsEntry("instructorScope", true)
                .containsEntry("visibilityStudentIds", List.of(21L));

        when(classes.getClassesByTeacher(TENANT, STAFF, 0, 50)).thenReturn(new ClassListData(List.of(B), 1, 0, 50));
        var revoked = read(subject, "assignment_submission_statistics", Map.of(), "after-reassignment", INSTRUCTOR);
        assertThat(revoked.outcome()).isEqualTo("not_found");
        assertThat(revoked.data()).isEmpty();
        verify(assignments).getChatbotSubmissionStats(TENANT, 31L, List.of(21L));
    }

    @Test
    void ambiguousAssignmentsRequireAChoiceBeforeReadingAnyRoster() {
        seedInstructor();
        var first = new AssignmentService.ChatbotAssignmentData(31L, "독해", 11L, "A반");
        var second = new AssignmentService.ChatbotAssignmentData(32L, "독해", 11L, "A반");
        when(assignments.searchChatbotAssignments(TENANT, List.of(11L), "독해", 0, 50))
                .thenReturn(List.of(first, second));
        var subject = turn("독해 과제 제출 현황");
        var ambiguous = read(subject, "resolve_assignment", Map.of("query", "독해"), "match", INSTRUCTOR);
        assertThat(ambiguous.outcome()).isEqualTo("ambiguous");
        var context = subject.getConversation().getContextJson();
        assertThat(context.path("candidateMappings").size()).isEqualTo(2);
        assertThat(context.path("selectedAssignmentId").isMissingNode()).isTrue();

        var rejected = read(subject, "assignment_submission_statistics",
                Map.of("selectionHandle", "stale-handle"), "invalid-choice", INSTRUCTOR);
        assertThat(rejected.outcome()).isEqualTo("denied");
        verify(assignments, never()).getAssignment(anyString(), anyLong());

        String selected = context.path("candidateMappings").get(1).path("handle").asText();
        when(assignments.getAssignment(TENANT, 32L)).thenReturn(Optional.of(
                new AssignmentService.AssignmentData(32L, "독해", "ACTIVE", null, null)));
        when(assignments.getChatbotSubmissionStats(TENANT, 32L, List.of(21L)))
                .thenReturn(new AssignmentService.ChatbotAssignmentStatsData(0, 0, List.of(), List.of()));
        when(students.getStudentsByIds(TENANT, List.of())).thenReturn(studentList(List.of()));
        var scoped = read(subject, "assignment_submission_statistics", Map.of("selectionHandle", selected), "selected", INSTRUCTOR);
        assertThat(scoped.outcome()).isEqualTo("empty");
        var updated = subject.getConversation().getContextJson();
        assertThat(updated.path("selectedAssignmentId").asLong()).isEqualTo(32L);
        assertThat(updated.has("candidateMappings")).isFalse();
        assertThat(updated.path("selectedHandles").get(0).asText()).isEqualTo(selected);
        verify(assignments, never()).getAssignment(TENANT, 31L);
    }

    @Test
    void directAssignmentLookupDistinguishesAnAmbiguousNameFromAnUnavailableAssignment() {
        when(classes.getAllClasses(TENANT, 0, 50)).thenReturn(new ClassListData(List.of(A, B), 2, 0, 50));
        var first = new AssignmentService.ChatbotAssignmentData(31L, "독해", 11L, "A반");
        var second = new AssignmentService.ChatbotAssignmentData(32L, "독해", 12L, "B반");
        when(assignments.searchChatbotAssignments(TENANT, List.of(11L, 12L), "독해", 0, 50)).thenReturn(
                List.of(), List.of(first, second), List.of(first));
        String operation = "assignment_submission_statistics";
        var args = Map.<String, Object>of("query", "독해");
        assertThat(read(turn("독해 과제"), operation, args, "missing-name", "MANAGER").outcome()).isEqualTo("not_found");
        assertThat(read(turn("독해 과제"), operation, args, "duplicate-name", "MANAGER").outcome()).isEqualTo("ambiguous");
        assertThat(read(turn("독해 과제"), operation, args, "deleted-data", "MANAGER").outcome()).isEqualTo("not_found");
        assertThat(read(turn("독해 과제"), operation, args, "student-session", "STUDENT").outcome()).isEqualTo("denied");
        verify(assignments).getAssignment(TENANT, 31L);
        verify(assignments, never()).getAssignment(TENANT, 32L);
        verify(assignments, never()).getChatbotSubmissionStats(anyString(), anyLong());
        verifyNoInteractions(students);
    }

    @Test
    void aClassChoiceUsesItsOwnHandleAndDoesNotReuseTheExamSelectedEarlier() {
        seedInstructor();
        when(classes.getClass(TENANT, 11L)).thenReturn(Optional.of(A));
        var subject = turn("A반 수강생");
        subject.getConversation().updateContext(mapper.valueToTree(Map.of("selectedExamId", 76L)));
        var proposed = read(subject, "class_members", Map.of("query", "A반"), "match", INSTRUCTOR);
        assertThat(proposed.outcome()).isEqualTo("success");
        String handle = subject.getConversation().getContextJson().path("candidateMappings").get(0).path("handle").asText();
        var roster = read(subject, "class_members", Map.of("selectionHandle", handle), "confirmed", INSTRUCTOR);
        assertThat(roster.scope()).isEqualTo("current members of A반");
        assertThat(roster.data()).containsEntry("students", List.of(new ChatbotStudentData(21L, ACTIVE.studentName(), true)));
        var state = subject.getConversation().getContextJson();
        assertThat(state.path("selectedClassId").asLong()).isEqualTo(11L);
        assertThat(state.path("selectedExamId").asLong()).isEqualTo(76L);
        verifyNoInteractions(exams);
    }

    @ParameterizedTest
    @ValueSource(longs = {-1L, 10001L, 4294967376L})
    void invalidLegacyScoreFiltersAreRejectedWithoutCommittingEvidence(long threshold) {
        var result = new ExamService.ChatbotExamStatisticsData(2, 75.0, Map.of(70, 1L, 80, 1L), now.toString());
        when(exams.getChatbotExamStatistics(TENANT, 76L)).thenReturn(result);
        var subject = turn("시험 성적 조건 조회");
        subject.getConversation().updateContext(mapper.valueToTree(Map.of("selectedExamId", 76L, "selectedExamName", "기말고사")));

        assertThatThrownBy(() -> read(subject, "exam_statistics", Map.of("filters", Map.of("scoreBelow", threshold)),
                "out-of-range", "OWNER")).isInstanceOf(AiException.class);
        assertThat(subject.getEvidenceJson()).isNull();
        assertThat(subject.getConversation().getContextJson().path("selectedExamId").asLong()).isEqualTo(76L);
    }

    @Test
    void nonexistentClassDoesNotFallBackToAllOfficialExamResults() {
        when(classes.getAllClasses(TENANT, 0, 50)).thenReturn(new ClassListData(List.of(A), 1, 0, 50));
        when(classes.getClass(TENANT, 11L)).thenReturn(Optional.of(A));
        var subject = turn("없는 반 기말고사 평균");
        subject.getConversation().updateContext(mapper.valueToTree(Map.of("selectedExamId", 76L, "selectedExamName", "기말고사")));
        var evidence = read(subject, "exam_statistics", Map.of("filters", Map.of("classNames", "없는 반")),
                "restricted", "OWNER");
        assertThat(evidence.outcome()).isEqualTo("not_found");
        assertThat(evidence.data()).isEmpty();
        verifyNoInteractions(exams);
    }

    @Test
    void legacyContinuationRetainsOnlySupportedFilters() {
        var result = new ExamService.ChatbotExamStatisticsData(2, 75.0, Map.of(70, 1L, 80, 1L), now.toString());
        when(exams.getChatbotExamStatistics(TENANT, 76L)).thenReturn(result);
        var subject = turn("기말고사 80점 미만");
        subject.getConversation().updateContext(mapper.valueToTree(Map.of("selectedExamId", 76L, "selectedExamName", "기말고사")));
        var evidence = read(subject, "exam_statistics",
                Map.of("filters", Map.of("scoreBelow", 80L, "page", 9L, "unsupported", "raw annotation")),
                "bounded", "OWNER");
        assertThat(evidence.outcome()).isEqualTo("success");
        assertThat(evidence.data()).containsEntry("resultCount", 1L);
        var filters = subject.getConversation().getContextJson().path("filters");
        assertThat(filters.size()).isOne();
        assertThat(filters.path("scoreBelow").asInt()).isEqualTo(80);
    }

    @Test
    void officialExamCandidatesExposeDisplayMetadataWithoutPrematureScoreReads() {
        var first = new ExamService.ChatbotExamData(51L, "기말고사", "GRADED", null, null, null);
        var second = new ExamService.ChatbotExamData(52L, "기말고사", "PASS_FAIL", null, null, null);
        when(exams.searchChatbotExams(TENANT, "기말고사")).thenReturn(List.of(), List.of(first, second), List.of(first));
        var arguments = Map.<String, Object>of("query", "기말고사");
        assertThat(read(turn("기말고사를 찾기"), "resolve_exam", arguments, "missing", "OWNER").outcome()).isEqualTo("not_found");

        var ambiguous = turn("기말고사를 찾기");
        assertThat(read(ambiguous, "resolve_exam", arguments, "duplicate", "OWNER").outcome()).isEqualTo("ambiguous");
        var context = mapper.valueToTree(legacy.modelContext(ambiguous.getConversation().getContextJson()));
        assertThat(context.path("candidates").size()).isEqualTo(2);
        assertThat(context.path("candidates").get(1).path("category").asText()).isEqualTo("PASS_FAIL");
        assertThat(context.toString()).doesNotContain("resourceId", "candidateMappings");

        var unique = read(turn("기말고사를 찾기"), "resolve_exam", arguments, "unique", "OWNER");
        assertThat(unique.outcome()).isEqualTo("success");
        verify(exams, never()).getChatbotExamStatistics(anyString(), anyLong());
        verifyNoInteractions(students);
    }

    @Test
    void legacyNameSearchDoesNotExposeWithdrawnStudentsOrTreatDuplicateNamesAsOne() {
        when(students.searchUserIds(TENANT, "가상 학생")).thenReturn(List.of(121L, 122L, 123L));
        when(students.getStudentsByUserIds(TENANT, List.of(121L, 122L, 123L))).thenReturn(
                studentList(List.of(WITHDRAWN)),
                studentList(List.of(ACTIVE, student(23L, ACTIVE.studentName(), true), WITHDRAWN)));
        var filters = Map.<String, Object>of("query", "가상 학생");
        var missing = read(turn("학생 조회"), "resolve_student", filters, "missing", "MANAGER");
        assertThat(missing.outcome()).isEqualTo("not_found");
        var subject = turn("학생 조회");
        var ambiguous = read(subject, "resolve_student", filters, "ambiguous", "OWNER");
        assertThat(ambiguous.outcome()).isEqualTo("ambiguous");

        var context = subject.getConversation().getContextJson();
        assertThat(context.path("candidateMappings").size()).isEqualTo(2);
        String handle = context.path("candidateMappings").get(1).path("handle").asText();
        legacy.rememberUserSelection(subject.getConversation(), handle);
        var chosen = subject.getConversation().getContextJson();
        assertThat(chosen.path("selectedStudentId").asLong()).isEqualTo(23L);
        assertThat(chosen.has("candidateMappings")).isFalse();
        assertThat(chosen.toString()).doesNotContain(WITHDRAWN.studentName());
        verifyNoInteractions(exams);
    }

    @Test
    void classLookupWithNoMatchOrDuplicateNameDoesNotReadAnyRoster() {
        var duplicate = new ClassData(12L, "A반", TENANT_ID, 52L, null, null);
        when(classes.getAllClasses(TENANT, 0, 50)).thenReturn(new ClassListData(List.of(A, duplicate), 2, 0, 50));
        when(classes.getClass(TENANT, 11L)).thenReturn(Optional.of(A));
        when(classes.getClass(TENANT, 12L)).thenReturn(Optional.of(duplicate));
        var absent = read(turn("없는 반 명단"), "class_members", Map.of("query", "없는 반"), "missing", "OWNER");
        assertThat(absent.outcome()).isEqualTo("not_found");
        var found = read(turn("A반 명단"), "class_members", Map.of("query", "A반"), "duplicate", "OWNER");
        assertThat(found.outcome()).isEqualTo("ambiguous");
        assertThat((List<?>) found.data().get("candidates")).hasSize(2);
        verifyNoInteractions(students);
    }

    @Test
    void unsupportedRoleCannotUseTheLegacyRosterOrCountPaths() {
        assertThat(read(turn("재원생 수"), "active_student_count", Map.of(), "count", "STUDENT").outcome()).isEqualTo("denied");
        assertThat(read(turn("재원생 명단"), "active_student_list", Map.of(), "list", "STUDENT").outcome()).isEqualTo("denied");
        assertThat(read(turn("학생 이름 검색"), "resolve_student", Map.of("query", "학생"), "student", "STUDENT").outcome())
                .isEqualTo("denied");
        verifyNoInteractions(students, staff, classes);
    }

    @Test
    void aSelectedClassRemovedFromTheCatalogCannotReturnItsOldRoster() {
        when(classes.getAllClasses(TENANT, 0, 50)).thenReturn(new ClassListData(List.of(A), 1, 0, 50));
        var subject = turn("A반 명단");
        subject.getConversation().updateContext(mapper.valueToTree(Map.of("selectedClassId", 11L)));
        var result = read(subject, "class_members", Map.of(), "removed", "OWNER");
        assertThat(result.outcome()).isEqualTo("not_found");
        assertThat(result.data()).isEmpty();
        verifyNoInteractions(students);
    }

    private void storeProof(ChatbotTurn subject, String scope, Map<String, Object> data) {
        subject.replaceEvidence(mapper.valueToTree(new EvidenceResponse("roster", "success", "complete", scope, now, data)));
    }

    private void assertRestricted(ChatbotTurn subject, JsonNode stored) {
        var response = legacy.history(subject, OWNER, INSTRUCTOR, stored).response();
        assertThat(response.path("templateCode").asText()).isEqualTo("limited");
        assertThat(response.toString()).doesNotContain(ACTIVE.studentName(), OUTSIDE.studentName());
    }

    private void seedInstructor() {
        when(staff.findActiveStaffIdByUserId(TENANT, OWNER)).thenReturn(Optional.of(STAFF));
        when(classes.getClassesByTeacher(TENANT, STAFF, 0, 50)).thenReturn(new ClassListData(List.of(A), 1, 0, 50));
        when(classes.getEnrolledStudentIds(TENANT, TENANT_ID, 11L)).thenReturn(List.of(21L, 22L));
        when(students.getStudentsByIds(TENANT, List.of(21L, 22L))).thenReturn(studentList(List.of(ACTIVE, WITHDRAWN)));
    }

    private ChatbotTurn turn(String text) {
        var conversation = new ChatbotConversation(OWNER, "fixture", now.plusSeconds(3600));
        return new ChatbotTurn(conversation, OWNER, "request", "hash", text, null, now);
    }

    private ChatbotTurnService.EvidenceResponse read(
            ChatbotTurn turn, String operation, Map<String, Object> arguments, String lookupId, String role) {
        return legacy.read(turn, new ChatbotTurnService.ReadRequest(1, "attempt", operation, arguments, lookupId), role);
    }

    private static StudentData student(long id, String name, boolean active) {
        return new StudentData(id, id + 100, name, null, null, active, null, null);
    }

    private static StudentListData studentList(List<StudentData> rows) {
        return new StudentListData(rows, rows.size(), 0, 50);
    }
}
