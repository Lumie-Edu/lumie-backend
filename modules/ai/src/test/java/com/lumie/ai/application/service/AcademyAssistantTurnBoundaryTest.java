package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.port.out.AcademyAssistantConversationPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantOutboxPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantTurnPersistencePort;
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

    @Mock private AcademyAssistantConversationPersistencePort conversations;
    @Mock private AcademyAssistantOutboxPersistencePort outbox;
    @Mock private AcademyAssistantTurnPersistencePort turns;
    @Mock private AuthService auth;
    @Mock private StudentService students;
    @Mock private StaffService staff;
    @Mock private ClassService classes;
    @Mock private ExamService exams;
    @Mock private AssignmentService assignments;
    @Mock private SemanticExecutionService semanticExecution;

    private AcademyAssistantTurnService service;

    @BeforeEach
    void setUp() {
        service = new AcademyAssistantTurnService(conversations, turns, outbox,
                new ObjectMapper().findAndRegisterModules(), auth, students, staff, classes, exams, assignments,semanticExecution);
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
        when(auth.getActiveUserRole(OWNER_ID)).thenReturn(Optional.empty());

        var result = org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.createConversation("create-key"));

        result.isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verify(conversations, never()).saveAndFlush(any());
    }

    @Test
    void instructorExamReadIsDeniedBeforeCallingExamProjection() {
        AcademyAssistantTurn turn = processingTurn("{}");
        when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(auth.getActiveUserRole(OWNER_ID)).thenReturn(Optional.of("INSTRUCTOR"));
        when(staff.findActiveStaffIdByUserId("tenant-a", OWNER_ID)).thenReturn(Optional.of(9L));

        var result = service.read(TURN_ID, 1, turn.getAttemptToken(), read("exam_statistics", Map.of()));

        assertThat(result.outcome()).isEqualTo("denied");
        verify(exams, never()).getAssistantExamStatistics(any(), any());
    }

    @Test
    void examStatisticsUseOnlyOfficialAggregateProjection() {
        AcademyAssistantTurn turn = processingTurn("{\"selectedExamId\":501}");
        when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(auth.getActiveUserRole(OWNER_ID)).thenReturn(Optional.of("OWNER"));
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
        when(auth.getActiveUserRole(OWNER_ID)).thenReturn(Optional.of("INSTRUCTOR"));
        when(staff.findActiveStaffIdByUserId("tenant-a", OWNER_ID)).thenReturn(Optional.of(9L));
        when(classes.getClassesByTeacher("tenant-a", 9L, 0, 50)).thenReturn(
                new ClassService.ClassListData(List.of(new ClassService.ClassData(303L, "A반", 7L, 9L,
                        null, null)), 1, 0, 50));
        when(assignments.getAssignment("tenant-a", 801L)).thenReturn(
                Optional.of(new AssignmentService.AssignmentData(801L, "과제", "ACTIVE", null, null)));
        when(classes.getEnrolledStudentIds("tenant-a", 7L, 303L)).thenReturn(List.of(1001L, 1002L));
        when(students.getStudentsByIds("tenant-a", List.of(1001L, 1002L))).thenReturn(new StudentService.StudentListData(List.of(
                new StudentService.StudentData(1001L, 2001L, "학생", null, null, true, null, null),
                new StudentService.StudentData(1002L, 2002L, "학생2", null, null, true, null, null)), 2, 0, 2));
        when(assignments.getAssistantSubmissionStats("tenant-a", 801L, List.of(1001L, 1002L))).thenReturn(
                new AssignmentService.AssistantAssignmentStatsData(2, 1, List.of(1001L), List.of(1001L, 1002L)));
        when(students.getStudentsByIds("tenant-a", List.of(1001L))).thenReturn(
                new StudentService.StudentListData(List.of(new StudentService.StudentData(
                        1001L, 2001L, "학생", "010-1234-5678", "010-9876-5432", true, null, null)), 1, 0, 1));

        var result = service.read(TURN_ID, 1, turn.getAttemptToken(), read("assignment_submission_statistics", Map.of()));

        assertThat(result.outcome()).isEqualTo("success");
        assertThat(result.data()).containsEntry("recipientCount", 2L).containsEntry("submittedCount", 1L).containsEntry("classId", 303L);
        assertThat(result.data().get("unsubmitted").toString()).contains("학생").doesNotContain("010-");
        verify(assignments).getAssistantSubmissionStats("tenant-a", 801L, List.of(1001L, 1002L));
        verify(assignments, never()).getAssistantSubmissionStats("tenant-a", 801L);
    }

    @Test
    void instructorCannotUseAssignmentContextOutsideAssignedClass() {
        AcademyAssistantTurn turn = processingTurn("{\"selectedAssignmentId\":801,\"selectedAssignmentClassId\":404}");
        when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(auth.getActiveUserRole(OWNER_ID)).thenReturn(Optional.of("INSTRUCTOR"));
        when(staff.findActiveStaffIdByUserId("tenant-a", OWNER_ID)).thenReturn(Optional.of(9L));
        when(classes.getClassesByTeacher("tenant-a", 9L, 0, 50)).thenReturn(
                new ClassService.ClassListData(List.of(new ClassService.ClassData(303L, "A반", 7L, 9L,
                        null, null)), 1, 0, 50));

        var result = service.read(TURN_ID, 1, turn.getAttemptToken(), read("assignment_submission_statistics", Map.of()));

        assertThat(result.outcome()).isEqualTo("not_found");
        verify(assignments, never()).getAssistantSubmissionStats(any(), any());
        verify(students, never()).getStudentsByIds(any(), any());
    }
    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> assignmentNameSearchCases() {
        return java.util.stream.Stream.of("OWNER","INSTRUCTOR").flatMap(role -> java.util.stream.Stream.of("resolve_assignment","assignment_submission_statistics")
                .map(operation -> org.junit.jupiter.params.provider.Arguments.of(role,operation)));
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("assignmentNameSearchCases")
    void assignmentNameSearchAlwaysUsesTheCurrentRolesPermittedClasses(String role,String operation) {
        var turn=processingTurn("{}");when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(auth.getActiveUserRole(OWNER_ID)).thenReturn(Optional.of(role));
        var data=new ClassService.ClassData(303L,"A반",7L,9L,null,null);
        List<Long> permitted;
        if (role.equals("INSTRUCTOR")) {
            when(staff.findActiveStaffIdByUserId("tenant-a", OWNER_ID)).thenReturn(Optional.of(9L));
            when(classes.getClassesByTeacher("tenant-a",9L,0,50)).thenReturn(new ClassService.ClassListData(List.of(data),1,0,50));permitted=List.of(303L);
        } else {
            when(classes.getAllClasses("tenant-a",0,50)).thenReturn(new ClassService.ClassListData(List.of(data,new ClassService.ClassData(404L,"B반",7L,10L,null,null)),2,0,50));permitted=List.of(303L,404L);
        }
        when(assignments.searchAssistantAssignments("tenant-a",permitted,"새 과제",0,50)).thenReturn(List.of());
        var response=service.read(TURN_ID,1,turn.getAttemptToken(),read(operation,Map.of("query","새 과제")));
        assertThat(response.outcome()).isEqualTo("not_found");
        verify(assignments).searchAssistantAssignments("tenant-a",permitted,"새 과제",0,50);
        verify(assignments,never()).getAssistantSubmissionStats(any(),any());
        verify(assignments,never()).getAssistantSubmissionStats(any(),any(),any());
        verify(students,never()).getStudentsByIds(any(),any());
    }

    @Test
    void ownerStudentListUsesMinimalStudentProjectionWithoutContactFields() {
        AcademyAssistantTurn turn = processingTurn("{}");
        when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(auth.getActiveUserRole(OWNER_ID)).thenReturn(Optional.of("OWNER"));
        when(students.listActiveStudents("tenant-a", 0, 50)).thenReturn(
                new StudentService.AssistantStudentListData(
                        List.of(new StudentService.AssistantStudentData(1001L, "학생", true)), 1, 0, 50, false));

        var result = service.read(TURN_ID, 1, turn.getAttemptToken(), read("active_student_list", Map.of()));

        assertThat(result.outcome()).isEqualTo("success");
        assertThat(result.data().get("students").toString()).contains("학생").doesNotContain("phone", "010-");
        assertThat(result.data()).containsEntry("totalCount", 1L).containsEntry("hasMore", false);
    }

    @Test
    void duplicateCreationAndRetryApplyTheSameCurrentRoleFilterAsHistory() {
        when(auth.getActiveUserRole(OWNER_ID)).thenReturn(Optional.of("INSTRUCTOR"));
        when(staff.findActiveStaffIdByUserId("tenant-a", OWNER_ID)).thenReturn(Optional.of(9L));
        var conversation = new AcademyAssistantConversation(OWNER_ID, "prior-owner-conversation", Instant.now().plusSeconds(300));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        var turn = new AcademyAssistantTurn(conversation, OWNER_ID, "same-request",
                "b51439c11dd32d9965559c9bbbc860e7a52466523b762e6e31dd58a0b65d9b04", "시험 평균", null, Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(turn, "id", TURN_ID);
        ReflectionTestUtils.setField(turn, "status", "COMPLETED");
        ReflectionTestUtils.setField(turn, "retryKey", "prior-retry");
        ReflectionTestUtils.setField(turn, "responseJson", parse("{\"templateCode\":\"facts\",\"scope\":\"official exam results\",\"text\":\"보호된 시험 평균 80점\"}"));
        when(conversations.findByIdAndOwnerIdForUpdate(3L, OWNER_ID)).thenReturn(Optional.of(conversation));
        when(turns.findById(TURN_ID)).thenReturn(Optional.of(turn));
        when(turns.findByIdForUpdate(TURN_ID)).thenReturn(Optional.of(turn));
        when(turns.findByConversationIdAndIdempotencyKey(3L, "same-request")).thenReturn(Optional.of(turn));

        assertThat(service.getTurn(3L, TURN_ID).response().toString()).contains("limited").doesNotContain("80점");
        var duplicate = service.createTurn(3L, "same-request", "시험 평균", null);
        assertThat(duplicate.duplicate()).isTrue();
        assertThat(duplicate.response().toString()).contains("limited").doesNotContain("80점");
        var retry = service.retryTurn(3L, TURN_ID, "retry-again");
        assertThat(retry.duplicate()).isTrue();
        assertThat(retry.response().toString()).contains("limited").doesNotContain("80점");
        verify(outbox, never()).save(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void historicalClassAnswerUsesItsOwnScopeAfterConversationSelectsAnotherClass(boolean originalStillAllowed) {
        when(auth.getActiveUserRole(OWNER_ID)).thenReturn(Optional.of("INSTRUCTOR"));
        when(staff.findActiveStaffIdByUserId("tenant-a", OWNER_ID)).thenReturn(Optional.of(9L));
        var turn = processingTurn("{\"selectedClassId\":303}");
        ReflectionTestUtils.setField(turn, "status", "COMPLETED");
        var evidence = new AcademyAssistantTurnService.EvidenceResponse("old-class", "success", "complete",
                "current members of 원래반", Instant.now(), Map.of("classId", 404L));
        turn.replaceEvidence(new ObjectMapper().findAndRegisterModules().valueToTree(evidence));
        ReflectionTestUtils.setField(turn, "responseJson", parse("{\"scope\":\"current members of 원래반\",\"text\":\"원래반 학생\",\"items\":[{\"id\":1001,\"studentName\":\"원래반 학생\"}]}"));
        when(turns.findById(TURN_ID)).thenReturn(Optional.of(turn));
        long allowedClass = originalStillAllowed ? 404L : 303L;
        when(classes.getClassesByTeacher("tenant-a", 9L, 0, 50)).thenReturn(
                new ClassService.ClassListData(List.of(new ClassService.ClassData(allowedClass, "담당반", 7L, 9L, null, null)), 1, 0, 50));
        if (originalStillAllowed) {
            when(classes.getEnrolledStudentIds("tenant-a", 7L, 404L)).thenReturn(List.of(1001L));
            when(students.getStudentsByIds("tenant-a", List.of(1001L))).thenReturn(new StudentService.StudentListData(
                    List.of(new StudentService.StudentData(1001L, 2001L, "원래반 학생", null, null, true, null, null)), 1, 0, 1));
        }
        var response = service.getTurn(3L, TURN_ID).response().toString();
        if (originalStillAllowed) assertThat(response).contains("원래반 학생");
        else assertThat(response).contains("limited").doesNotContain("원래반 학생");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"single_allowed","lost_recipient","missing_flag","false_flag","missing_ids","ids_not_list","nonnumeric_ids",
            "all_evidence_allowed","second_recipient_lost","second_class_lost","mixed_class_proof","unrelated_scope","empty_evidence","null_extra_proof","null_extra_data"})
    void historicalAssignmentAnswerRequiresEveryStoredRecipientToRemainVisible(String scenario) {
        when(auth.getActiveUserRole(OWNER_ID)).thenReturn(Optional.of("INSTRUCTOR"));
        when(staff.findActiveStaffIdByUserId("tenant-a", OWNER_ID)).thenReturn(Optional.of(9L));
        if (!List.of("empty_evidence","null_extra_proof","null_extra_data","unrelated_scope").contains(scenario)) {
            when(classes.getClassesByTeacher("tenant-a", 9L, 0, 50)).thenReturn(new ClassService.ClassListData(
                    List.of(new ClassService.ClassData(303L, "A반", 7L, 9L, null, null)), 1, 0, 50));
        }
        if (!List.of("missing_flag","false_flag","second_class_lost","mixed_class_proof","unrelated_scope","empty_evidence","null_extra_proof","null_extra_data").contains(scenario)) {
            when(classes.getEnrolledStudentIds("tenant-a", 7L, 303L)).thenReturn(List.of(1001L));
            when(students.getStudentsByIds("tenant-a", List.of(1001L))).thenReturn(new StudentService.StudentListData(
                    List.of(new StudentService.StudentData(1001L, 2001L, "허용 학생", null, null, true, null, null)), 1, 0, 1));
        }
        var turn = processingTurn("{}");
        ReflectionTestUtils.setField(turn, "status", "COMPLETED");
        var data=new java.util.LinkedHashMap<String,Object>();data.put("classId",303L);data.put("instructorScope",true);data.put("visibilityStudentIds",List.of(1001L));
        switch(scenario) {
            case "lost_recipient" -> data.put("visibilityStudentIds",List.of(1001L,1002L));
            case "missing_flag" -> data.remove("instructorScope");
            case "false_flag" -> data.put("instructorScope",false);
            case "missing_ids" -> data.remove("visibilityStudentIds");
            case "ids_not_list" -> data.put("visibilityStudentIds","1001");
            case "nonnumeric_ids" -> data.put("visibilityStudentIds",List.of("1001"));
            case "mixed_class_proof" -> data.remove("classId");
            default -> { }
        }
        var evidence = new AcademyAssistantTurnService.EvidenceResponse("assignment", "success", "complete", "assignment recipient roster", Instant.now(),data);
        var all=new java.util.ArrayList<AcademyAssistantTurnService.EvidenceResponse>();all.add(evidence);
        if (List.of("all_evidence_allowed","second_recipient_lost","second_class_lost","mixed_class_proof","unrelated_scope").contains(scenario)) {
            all.add(new AcademyAssistantTurnService.EvidenceResponse("other", "success", "complete",scenario.equals("unrelated_scope")?"official exam results":"assignment recipient roster",Instant.now(),
                    Map.of("classId",scenario.equals("second_class_lost")?404L:303L,"instructorScope",true,"visibilityStudentIds",List.of(scenario.equals("second_recipient_lost")?1002L:1001L))));
        }
        if (scenario.equals("empty_evidence")) all.clear();
        if (scenario.equals("null_extra_proof")) all.add(null);
        if (scenario.equals("null_extra_data")) all.add(new AcademyAssistantTurnService.EvidenceResponse("null-data","success","complete","assignment recipient roster",Instant.now(),null));
        var mapper=new ObjectMapper().findAndRegisterModules();turn.replaceEvidence(mapper.valueToTree(all.size()==1?evidence:all));
        ReflectionTestUtils.setField(turn, "responseJson", parse("{\"scope\":\"assignment recipient roster\",\"text\":\"저장된 과제 현황\"}"));
        when(turns.findById(TURN_ID)).thenReturn(Optional.of(turn));
        var response = service.getTurn(3L, TURN_ID).response().toString();
        if (List.of("single_allowed","all_evidence_allowed").contains(scenario)) assertThat(response).contains("저장된 과제 현황");
        else assertThat(response).contains("limited").doesNotContain("저장된 과제 현황");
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
