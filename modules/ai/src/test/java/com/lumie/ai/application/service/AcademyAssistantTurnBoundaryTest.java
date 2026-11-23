package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.adapter.out.persistence.AcademyAssistantConversationJpaRepository;
import com.lumie.ai.adapter.out.persistence.AcademyAssistantOutboxJpaRepository;
import com.lumie.ai.adapter.out.persistence.AcademyAssistantTurnJpaRepository;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.auth.api.AuthService;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.exam.api.ExamService;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/** Acceptance-focused coverage for role gates and privacy-shaped read projections. */
@ExtendWith(MockitoExtension.class)
class AcademyAssistantTurnBoundaryTest {

    private static final long OWNER_ID = 41L;
    private static final long TURN_ID = 12L;

    @Mock private AcademyAssistantConversationJpaRepository conversations;
    @Mock private AcademyAssistantOutboxJpaRepository outbox;
    @Mock private AcademyAssistantTurnJpaRepository turns;
    @Mock private AuthService auth;
    @Mock private StudentService students;
    @Mock private StaffService staff;
    @Mock private ClassService classes;
    @Mock private ExamService exams;
    @Mock private AssignmentService assignments;

    private AcademyAssistantTurnService service;

    @BeforeEach
    void setUp() {
        service = new AcademyAssistantTurnService(conversations, turns, outbox,
                new ObjectMapper().findAndRegisterModules(), auth, students, staff, classes, exams, assignments);
        TenantContextHolder.setTenant("tenant-a");
        TenantContextHolder.setTenantId(7L);
        UserContextHolder.setUserId(OWNER_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
    }

    @Test
    void anonymousOrFormerStaffCannotCreateAConversation() {
        when(auth.getUserRoles(List.of(OWNER_ID))).thenReturn(Map.of());

        var result = org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.createConversation("create-key"));

        result.isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verify(conversations, never()).saveAndFlush(any());
    }

    @Test
    void instructorExamReadIsDeniedBeforeCallingExamProjection() {
        AcademyAssistantTurn turn = processingTurn("{}");
        when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(auth.getUserRoles(List.of(OWNER_ID))).thenReturn(Map.of(OWNER_ID, "INSTRUCTOR"));
        when(staff.getStaffByUserId("tenant-a", OWNER_ID)).thenReturn(Optional.of(activeStaff()));

        var result = service.read(TURN_ID, 1, turn.getAttemptToken(), read("exam_statistics", Map.of()));

        assertThat(result.outcome()).isEqualTo("denied");
        verify(exams, never()).getAssistantExamStatistics(any(), any());
    }

    @Test
    void examStatisticsUseOnlyOfficialAggregateProjection() {
        AcademyAssistantTurn turn = processingTurn("{\"selectedExamId\":501}");
        when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(auth.getUserRoles(List.of(OWNER_ID))).thenReturn(Map.of(OWNER_ID, "OWNER"));
        when(exams.getAssistantExamStatistics("tenant-a", 501L)).thenReturn(
                new ExamService.AssistantExamStatisticsData(3, 82.5, Map.of(80, 2L, 90, 1L), "2026-01-02T03:04:05Z"));

        var result = service.read(TURN_ID, 1, turn.getAttemptToken(), read("exam_statistics", Map.of()));

        assertThat(result.outcome()).isEqualTo("success");
        assertThat(result.data()).containsEntry("resultCount", 3L).containsEntry("averageScore", 82.5);
        assertThat(result.data()).containsKey("scoreDistribution").doesNotContainKeys("studentNames", "phoneNumbers", "answers");
        assertThat(result.asOf()).isEqualTo(Instant.parse("2026-01-02T03:04:05Z"));
    }

    @Test
    void instructorAssignmentStatsAreBoundToAssignedClassAndStripStudentContactData() {
        AcademyAssistantTurn turn = processingTurn("{\"selectedAssignmentId\":801,\"selectedAssignmentClassId\":303}");
        when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(auth.getUserRoles(List.of(OWNER_ID))).thenReturn(Map.of(OWNER_ID, "INSTRUCTOR"));
        when(staff.getStaffByUserId("tenant-a", OWNER_ID)).thenReturn(Optional.of(activeStaff()));
        when(classes.getClassesByTeacher("tenant-a", 9L, 0, 50)).thenReturn(
                new ClassService.ClassListData(List.of(new ClassService.ClassData(303L, "A반", 7L, 9L,
                        null, null)), 1, 0, 50));
        when(assignments.getAssignment("tenant-a", 801L)).thenReturn(
                Optional.of(new AssignmentService.AssignmentData(801L, "과제", "ACTIVE", null, null)));
        when(assignments.getAssistantSubmissionStats("tenant-a", 801L)).thenReturn(
                new AssignmentService.AssistantAssignmentStatsData(2, 1, List.of(1001L)));
        when(students.getStudentsByIds("tenant-a", List.of(1001L))).thenReturn(
                new StudentService.StudentListData(List.of(new StudentService.StudentData(
                        1001L, 2001L, "학생", "010-1234-5678", "010-9876-5432", true, null, null)), 1, 0, 1));

        var result = service.read(TURN_ID, 1, turn.getAttemptToken(), read("assignment_submission_statistics", Map.of()));

        assertThat(result.outcome()).isEqualTo("success");
        assertThat(result.data()).containsEntry("recipientCount", 2L).containsEntry("submittedCount", 1L);
        assertThat(result.data().get("unsubmitted").toString()).contains("학생").doesNotContain("010-");
        verify(assignments).getAssistantSubmissionStats("tenant-a", 801L);
    }

    @Test
    void instructorCannotUseAssignmentContextOutsideAssignedClass() {
        AcademyAssistantTurn turn = processingTurn("{\"selectedAssignmentId\":801,\"selectedAssignmentClassId\":404}");
        when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(auth.getUserRoles(List.of(OWNER_ID))).thenReturn(Map.of(OWNER_ID, "INSTRUCTOR"));
        when(staff.getStaffByUserId("tenant-a", OWNER_ID)).thenReturn(Optional.of(activeStaff()));
        when(classes.getClassesByTeacher("tenant-a", 9L, 0, 50)).thenReturn(
                new ClassService.ClassListData(List.of(new ClassService.ClassData(303L, "A반", 7L, 9L,
                        null, null)), 1, 0, 50));

        var result = service.read(TURN_ID, 1, turn.getAttemptToken(), read("assignment_submission_statistics", Map.of()));

        assertThat(result.outcome()).isEqualTo("not_found");
        verify(assignments, never()).getAssistantSubmissionStats(any(), any());
        verify(students, never()).getStudentsByIds(any(), any());
    }

    @Test
    void ownerStudentListUsesMinimalStudentProjectionWithoutContactFields() {
        AcademyAssistantTurn turn = processingTurn("{}");
        when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(auth.getUserRoles(List.of(OWNER_ID))).thenReturn(Map.of(OWNER_ID, "OWNER"));
        when(students.listActiveStudents("tenant-a", 0, 50)).thenReturn(
                new StudentService.AssistantStudentListData(
                        List.of(new StudentService.AssistantStudentData(1001L, "학생", true)), 1, 0, 50, false));

        var result = service.read(TURN_ID, 1, turn.getAttemptToken(), read("active_student_list", Map.of()));

        assertThat(result.outcome()).isEqualTo("success");
        assertThat(result.data().get("students").toString()).contains("학생").doesNotContain("phone", "010-");
        assertThat(result.data()).containsEntry("totalCount", 1L).containsEntry("hasMore", false);
    }

    private AcademyAssistantTurn processingTurn(String contextJson) {
        AcademyAssistantConversation conversation = new AcademyAssistantConversation(
                OWNER_ID, "creation-key", Instant.now().plusSeconds(300));
        conversation.updateContext(parse(contextJson));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        AcademyAssistantTurn turn = new AcademyAssistantTurn(conversation, OWNER_ID, "request-key", "fingerprint",
                "조회", null, Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(turn, "id", TURN_ID);
        turn.claim(Instant.now(), Instant.now().plusSeconds(30));
        return turn;
    }

    private StaffService.StaffData activeStaff() {
        return new StaffService.StaffData(9L, OWNER_ID, "staff", "교사", null, null,
                true, "ACTIVE", null, null);
    }

    private AcademyAssistantTurnService.ReadRequest read(String operation, Map<String, Object> arguments) {
        return new AcademyAssistantTurnService.ReadRequest(1, "unused", operation, arguments, "lookup-1");
    }

    private com.fasterxml.jackson.databind.JsonNode parse(String json) {
        try {
            return new ObjectMapper().readTree(json);
        } catch (java.io.IOException exception) {
            throw new AssertionError(exception);
        }
    }
}
