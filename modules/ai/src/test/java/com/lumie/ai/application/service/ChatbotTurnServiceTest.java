package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.port.out.ChatbotConversationPersistencePort;
import com.lumie.ai.application.port.out.ChatbotOutboxPersistencePort;
import com.lumie.ai.application.port.out.ChatbotTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotOutbox;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.auth.api.AuthService;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.exam.api.ExamService;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ChatbotTurnServiceTest {

    @Mock private ChatbotConversationPersistencePort conversations;
    @Mock private ChatbotTurnPersistencePort turns;
    @Mock private ChatbotOutboxPersistencePort outbox;
    @Mock private AuthService authService;
    @Mock private StudentService students;
    @Mock private StaffService staffService;
    @Mock private ClassService classService;
    @Mock private ExamService examService;
    @Mock private AssignmentService assignmentService;
    @Mock private SemanticExecutionService semanticExecution;
    @Mock private SemanticAttemptFence attempts;

    private ChatbotTurnService service;

    @BeforeEach
    void setUp() {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var legacy = new LegacyChatbotSupport(mapper, new LegacyChatbotEvidenceRenderer(mapper), students, staffService, classService, examService, assignmentService);
        service = new ChatbotTurnService(conversations, turns, outbox, mapper, authService, staffService,
                semanticExecution, legacy, attempts);
        TenantContextHolder.setTenant("tenant-a");
        TenantContextHolder.setTenantId(7L);
        UserContextHolder.setUserId(41L);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
    }

    @Test
    void completedTurnRedeliveryAfterItsProcessingDeadlinePreservesTheFinalOutput() {
        var mapper=new ObjectMapper();
        var conversation=new ChatbotConversation(41L,"late-completed",Instant.now().plusSeconds(3600));
        var turn=new ChatbotTurn(conversation,41L,"late-completed","hash","질문",null,Instant.now().minusSeconds(60));
        var response=mapper.createObjectNode().put("text","완료 답변");
        var proof=mapper.createObjectNode().put("completionId","retained-authorization");
        var finished=Instant.now().minusSeconds(120);
        turn.completeWithAuthorization(response,proof,finished);
        var event=java.util.UUID.randomUUID();
        when(attempts.lock(12L)).thenReturn(turn);
        when(outbox.findByEventIdAndTurnId(event,12L)).thenReturn(Optional.of(new ChatbotOutbox(turn,1,event,mapper.createObjectNode())));
        assertThat(service.claim(12L,event,1).claimStatus()).isEqualTo("completed");
        assertThat(turn.getStatus()).isEqualTo("COMPLETED");
        assertThat(turn.getFinishedAt()).isEqualTo(finished);
        assertThat(turn.getResponseJson()).isEqualTo(response);
        assertThat(turn.getEvidenceJson()).isEqualTo(proof);
    }

    @Test
    void rejectsBlankMessageBeforeCreatingTurnOrOutbox() {
        assertThatThrownBy(() -> service.createTurn(3L, "request-1", "   ", null))
                .isInstanceOf(AiException.class);

        verify(conversations, never()).findByIdAndOwnerId(any(), any());
        verify(turns, never()).saveAndFlush(any());
        verify(outbox, never()).save(any());
    }

    @Test
    void rollingV1ClaimNeverExposesPrivateV2CanonicalStateToTheOldModel() throws Exception {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var mapper = new ObjectMapper();
        var conversation = new ChatbotConversation(41L,"creation-private-state",Instant.now().plusSeconds(60));
        conversation.updateContext(mapper.readTree("""
                {"selectedStudentName":"가상 학생","filters":{"classNames":"가상 A반","scoreBelow":80},"newServerMetadata":{"canonicalId":999},"semanticV2":{"schemaVersion":2,"selectedRefs":[{"resource":{"id":998,"kind":"STUDENT"}}]}}
                """));
        var turn = new ChatbotTurn(conversation,41L,"request-private-state","hash","학생 현황",null,Instant.now().plusSeconds(30));
        var eventId = java.util.UUID.randomUUID();
        when(attempts.lock(12L)).thenReturn(turn);
        when(outbox.findByEventIdAndTurnId(eventId,12L)).thenReturn(Optional.of(
                new ChatbotOutbox(turn,1,eventId,mapper.createObjectNode())));
        var claim = service.claim(12L,eventId,1);
        assertThat(claim.claimStatus()).isEqualTo("claimed");
        assertThat(claim.context()).doesNotContainKey("semanticV2");
        assertThat(claim.context()).doesNotContainKey("newServerMetadata");
        assertThat(claim.context()).containsEntry("selectedStudentName","가상 학생");
        assertThat(claim.context().get("filters")).isEqualTo(Map.of("classNames","가상 A반","scoreBelow",80));
    }

    @Test
    void v2StoredAnswerIsHiddenWhenCurrentAuthorizationRejectsItsEvidence() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var conversation=new ChatbotConversation(41L,"v2-history",Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(conversation,"id",3L);
        var turn=new ChatbotTurn(conversation,41L,"v2-history-turn","hash","학생 수",null,Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(turn,"id",12L);
        turn.complete(new ObjectMapper().createObjectNode().put("semanticVersion",2).put("text","보호된 3명"),Instant.now());
        when(turns.findById(12L)).thenReturn(Optional.of(turn));
        when(semanticExecution.canView(turn,41L)).thenReturn(false);
        var response=service.getTurn(3L,12L);
        assertThat(response.response().toString()).contains("현재 권한").doesNotContain("보호된 3명");
    }

    @Test
    void persistsTurnAndOutboxWithTenantScopedMinimalEvent() throws Exception {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-1", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L)).thenReturn(Optional.of(conversation));
        when(turns.findByConversationIdAndIdempotencyKey(3L, "request-1"))
                .thenReturn(Optional.empty());
        when(turns.existsByConversationIdAndStatusIn(3L, java.util.List.of(ChatbotTurn.Status.PENDING, ChatbotTurn.Status.PROCESSING)))
                .thenReturn(false);
        when(turns.saveAndFlush(any(ChatbotTurn.class))).thenAnswer(invocation -> {
            ChatbotTurn turn = invocation.getArgument(0);
            ReflectionTestUtils.setField(turn, "id", 12L);
            ReflectionTestUtils.setField(turn, "userMessageId", 120L);
            ReflectionTestUtils.setField(turn, "assistantMessageId", 121L);
            return turn;
        });

        ChatbotTurnService.TurnResponse response = service.createTurn(
                3L, "request-1", "현재 활성 학생 수는?", null);

        assertThat(response.status()).isEqualTo("PENDING");
        assertThat(response.turnId()).isEqualTo(12L);
        ArgumentCaptor<ChatbotOutbox> eventCaptor = ArgumentCaptor.forClass(ChatbotOutbox.class);
        verify(outbox).save(eventCaptor.capture());
        var event = eventCaptor.getValue().getPayload();
        assertThat(event.get("version").asInt()).isEqualTo(1);
        assertThat(event.get("tenantSlug").asText()).isEqualTo("tenant-a");
        assertThat(event.get("turnId").asText()).isEqualTo("12");
        assertThat(event.has("message")).isFalse();
        assertThat(event.has("ownerId")).isFalse();
    }

    @Test
    void selectedCandidateMustBelongToTheConversationCandidateSet() throws Exception {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-2", Instant.now().plusSeconds(60));
        conversation.updateContext(new ObjectMapper().readTree("""
                {"lastOperation":"resolve_exam","selectionTarget":"exam","candidates":[{"handle":"handle-42","name":"수학 1회"}],"candidateMappings":[{"handle":"handle-42","resourceId":42,"resourceType":"exam","name":"수학 1회"}]}
                """));
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L)).thenReturn(Optional.of(conversation));

        assertThatThrownBy(() -> service.createTurn(3L, "request-2", "다른 시험을 보여줘", "handle-43"))
                .isInstanceOf(AiException.class);

        verify(turns, never()).saveAndFlush(any());
        verify(outbox, never()).save(any());
    }
    @Test void selectionWithoutAnyContextCannotRouteToSemanticOrCreateWork() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var conversation=new ChatbotConversation(41L,"empty-selection-context",Instant.now().plusSeconds(3600));
        when(conversations.findByIdAndOwnerIdForUpdate(3L,41L)).thenReturn(Optional.of(conversation));
        assertThat(conversation.getContextJson()).isNull();
        assertThatThrownBy(() -> service.createTurn(3L,"unknown-selection","조회","unknown-handle"))
                .isInstanceOf(AiException.class);
        verify(turns,never()).saveAndFlush(any());verify(outbox,never()).save(any());
        org.mockito.Mockito.verifyNoInteractions(semanticExecution);
    }
    @Test
    void disabledOwnerCannotClaimOrReadLegacyWork() {
        var now = Instant.now();
        var conversation = new ChatbotConversation(41L, "owner-access", now.plusSeconds(120));
        var pending = new ChatbotTurn(conversation, 41L, "pending", "hash", "question", null,
                now.plusSeconds(45));
        var claimed = new ChatbotTurn(conversation, 41L, "claimed", "hash", "question", null,
                now.plusSeconds(45));
        ReflectionTestUtils.setField(pending, "id", 12L);
        ReflectionTestUtils.setField(claimed, "id", 13L);
        String attempt = claimed.claim(now, now.plusSeconds(30));
        UUID eventId = UUID.randomUUID();
        when(attempts.lock(12L)).thenReturn(pending);
        when(attempts.lock(13L)).thenReturn(claimed);
        when(outbox.findByEventIdAndTurnId(eventId, 12L)).thenReturn(Optional.of(
                new ChatbotOutbox(pending, 1, eventId, new ObjectMapper().createObjectNode())));
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.empty());

        var claim = service.claim(12L, eventId, 1);
        assertThat(claim.claimStatus()).isEqualTo("denied");
        assertThat(claim.attemptToken()).isNull();
        var read = service.read(13L, 1, attempt,
                new ChatbotTurnService.ReadRequest(1, attempt, "active_student_count", Map.of(), "read"));
        assertThat(read.outcome()).isEqualTo("denied");
        org.mockito.Mockito.verifyNoInteractions(staffService, students);
    }

    @Test void failedTerminalClaimAfterDeadlineDoesNotExpireOrReopenTheResult() {
        var now=Instant.now();var conversation=new ChatbotConversation(41L,"failed-terminal",now.plusSeconds(3600));
        var turn=new ChatbotTurn(conversation,41L,"failed-terminal","hash","question",null,now.minusSeconds(1));
        var finished=now.minusSeconds(2);turn.failPermanently(finished);var event=java.util.UUID.randomUUID();
        when(attempts.lock(12L)).thenReturn(turn);
        when(outbox.findByEventIdAndTurnId(event,12L)).thenReturn(Optional.of(new ChatbotOutbox(turn,1,event,new ObjectMapper().createObjectNode())));
        assertThat(service.claim(12L,event,1).claimStatus()).isEqualTo("completed");
        assertThat(turn.getStatus()).isEqualTo("FAILED");assertThat(turn.getFinishedAt()).isEqualTo(finished);assertThat(turn.getGeneration()).isEqualTo(1);
        assertThat(turn.getDeadlineAt()).isEqualTo(now.minusSeconds(1));verify(outbox,never()).save(any());
        org.mockito.Mockito.verifyNoInteractions(authService,staffService);
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(strings={"retry","inactive","second_generation"})
    void workerFailureDecisionSeparatesActorGenerationAndRemainingBudget(String scenario) {
        var now=Instant.now();var conversation=new ChatbotConversation(41L,"failure-decision",now.plusSeconds(3600));
        var turn=new ChatbotTurn(conversation,41L,"failure-decision","hash","question",null,now.plusSeconds(45));
        ReflectionTestUtils.setField(turn,"id",12L);
        if (scenario.equals("second_generation")) turn.scheduleRetry(now.plusSeconds(45));
        turn.claim(now,now.plusSeconds(15));int generation=turn.getGeneration();var event=java.util.UUID.randomUUID();
        when(attempts.lock(12L)).thenReturn(turn);
        when(outbox.findByEventIdAndTurnId(event,12L)).thenReturn(Optional.of(new ChatbotOutbox(turn,generation,event,new ObjectMapper().createObjectNode())));
        if (!scenario.equals("second_generation")) when(authService.getActiveUserRole(41L)).thenReturn(scenario.equals("inactive")?Optional.empty():Optional.of("OWNER"));
        var response=service.fail(12L,event,generation);
        if (scenario.equals("retry")) {
            assertThat(response.status()).isEqualTo("retry_scheduled");assertThat(turn.getStatus()).isEqualTo("PENDING");
            assertThat(turn.getDeadlineAt()).isBeforeOrEqualTo(now.plusSeconds(45));verify(outbox).save(any());
        } else {
            assertThat(response.status()).isEqualTo("failed");assertThat(turn.getStatus()).isEqualTo("FAILED");verify(outbox,never()).save(any());
        }
    }

    @Test
    void selectingAnExamCandidateStoresOnlyTheChosenScopedReference() throws Exception {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-3", Instant.now().plusSeconds(60));
        conversation.updateContext(new ObjectMapper().readTree("""
                {"lastOperation":"resolve_exam","selectionTarget":"exam","candidates":[{"handle":"handle-42","name":"수학 1회"}],"candidateMappings":[{"handle":"handle-42","resourceId":42,"resourceType":"exam","name":"수학 1회"}]}
                """));
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L)).thenReturn(Optional.of(conversation));
        AtomicReference<ChatbotTurn> savedTurn = new AtomicReference<>();
        when(turns.findByConversationIdAndIdempotencyKey(3L, "request-3"))
                .thenAnswer(invocation -> Optional.ofNullable(savedTurn.get()));
        when(turns.existsByConversationIdAndStatusIn(3L, java.util.List.of(ChatbotTurn.Status.PENDING, ChatbotTurn.Status.PROCESSING)))
                .thenReturn(false);
        when(turns.saveAndFlush(any(ChatbotTurn.class))).thenAnswer(invocation -> {
            ChatbotTurn turn = invocation.getArgument(0);
            ReflectionTestUtils.setField(turn, "id", 13L);
            savedTurn.set(turn);
            return turn;
        });

        service.createTurn(3L, "request-3", "시험 결과를 알려줘", "handle-42");
        var duplicate = service.createTurn(3L, "request-3", "시험 결과를 알려줘", "handle-42");

        var context = new ObjectMapper().convertValue(conversation.getContextJson(), java.util.Map.class);
        assertThat(context.get("selectedExamId")).isEqualTo(42);
        assertThat(context).doesNotContainKey("candidates");
        assertThat(duplicate.duplicate()).isTrue();
        verify(outbox).save(any(ChatbotOutbox.class));
    }

    @Test
    void activeStudentCountReturnsOnlyTheOfficialAggregateProjection() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-4", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        ChatbotTurn turn = new ChatbotTurn(conversation, 41L, "request-4", "hash",
                "활성 학생 수는?", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        when(students.countActiveStudents("tenant-a")).thenReturn(3L);

        var result = service.read(12L, 1, attempt,
                new ChatbotTurnService.ReadRequest(1, attempt, "active_student_count", java.util.Map.of(), "lookup-1"));

        assertThat(result.outcome()).isEqualTo("success");
        assertThat(result.data()).containsEntry("count", 3L);
        assertThat(result.data()).doesNotContainKey("students");
    }

    @Test
    void directExamStatisticsQueryResolvesOneExamAndKeepsItInConversationContext() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-exam-lookup", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        ChatbotTurn turn = new ChatbotTurn(conversation, 41L, "request-exam-lookup", "hash",
                "아직 아무도 안 본 E0 시험 평균은?", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        when(examService.searchChatbotExams("tenant-a", "E0")).thenReturn(List.of(
                new ExamService.ChatbotExamData(501L, "E0", "GRADED", "ABSOLUTE", "NINE_GRADE", null)));
        when(examService.getChatbotExamStatistics("tenant-a", 501L)).thenReturn(
                new ExamService.ChatbotExamStatisticsData(0, null, Map.of(), "2026-11-25T00:00:00Z"));

        var evidence = service.read(12L, 1, attempt,
                new ChatbotTurnService.ReadRequest(1, attempt, "exam_statistics",
                        Map.of("query", "E0"), "exam-lookup"));

        assertThat(evidence.outcome()).isEqualTo("empty");
        assertThat(evidence.scope()).isEqualTo("official exam results");
        assertThat(evidence.data()).containsEntry("resultCount", 0L);
        assertThat(conversation.getContextJson().path("selectedExamId").asLong()).isEqualTo(501L);
        verify(examService).getChatbotExamStatistics("tenant-a", 501L);
    }

    @Test
    void explicitExamQueryReplacesPreviouslySelectedExam() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-exam-lookup", Instant.now().plusSeconds(60));
        conversation.updateContext(new ObjectMapper().createObjectNode()
                .put("selectedExamId", 999L).put("selectedExamName", "이전 시험"));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        ChatbotTurn turn = new ChatbotTurn(conversation, 41L, "request-exam-lookup", "hash",
                "아직 아무도 안 본 E0 시험 평균은?", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        when(examService.searchChatbotExams("tenant-a", "E0")).thenReturn(List.of(
                new ExamService.ChatbotExamData(501L, "E0", "GRADED", "ABSOLUTE", "NINE_GRADE", null)));
        when(examService.getChatbotExamStatistics("tenant-a", 501L)).thenReturn(
                new ExamService.ChatbotExamStatisticsData(0, null, Map.of(), "2026-11-25T00:00:00Z"));

        var evidence = service.read(12L, 1, attempt,
                new ChatbotTurnService.ReadRequest(1, attempt, "exam_statistics",
                        Map.of("query", "E0"), "exam-lookup"));

        assertThat(evidence.outcome()).isEqualTo("empty");
        assertThat(evidence.scope()).isEqualTo("official exam results");
        assertThat(evidence.data()).containsEntry("resultCount", 0L);
        assertThat(conversation.getContextJson().path("selectedExamId").asLong()).isEqualTo(501L);
        verify(examService).getChatbotExamStatistics("tenant-a", 501L);
    }

    @Test
    void directAssignmentStatisticsQueryResolvesOneAssignmentWithinAllowedClasses() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-assignment-lookup", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        ChatbotTurn turn = new ChatbotTurn(conversation, 41L, "request-assignment-lookup", "hash",
                "A1 과제 제출률 알려줘.", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        when(classService.getAllClasses("tenant-a", 0, 50)).thenReturn(
                new ClassService.ClassListData(
                        List.of(new ClassService.ClassData(303L, "A반", 7L, 9L, null, null)), 1, 0, 50));
        when(assignmentService.searchChatbotAssignments("tenant-a", List.of(303L), "A1", 0, 50))
                .thenReturn(List.of(new AssignmentService.ChatbotAssignmentData(801L, "A1", 303L, "A반")));
        when(assignmentService.getAssignment("tenant-a", 801L)).thenReturn(
                Optional.of(new AssignmentService.AssignmentData(801L, "A1", "ACTIVE", null, null)));
        when(assignmentService.getChatbotSubmissionStats("tenant-a", 801L)).thenReturn(
                new AssignmentService.ChatbotAssignmentStatsData(4, 3, List.of(1001L)));
        when(students.getStudentsByIds("tenant-a", List.of(1001L))).thenReturn(
                new StudentService.StudentListData(
                        List.of(new StudentService.StudentData(1001L, 2001L, "테스트 학생", null, null, true, null, null)),
                        1, 0, 1));

        var evidence = service.read(12L, 1, attempt,
                new ChatbotTurnService.ReadRequest(1, attempt, "assignment_submission_statistics",
                        Map.of("query", "A1"), "assignment-lookup"));

        assertThat(evidence.outcome()).isEqualTo("success");
        assertThat(evidence.scope()).isEqualTo("assignment recipient roster");
        assertThat(evidence.data()).containsEntry("recipientCount", 4L).containsEntry("submittedCount", 3L);
        assertThat(conversation.getContextJson().path("selectedAssignmentId").asLong()).isEqualTo(801L);
        assertThat(conversation.getContextJson().path("selectedAssignmentClassId").asLong()).isEqualTo(303L);
        verify(assignmentService).getChatbotSubmissionStats("tenant-a", 801L);
        service.complete(12L, new ChatbotTurnService.CompletionRequest(
                1, attempt, "completion-rate-only", "completed", List.of(evidence.evidenceId()), "facts", null));
        var rendered = (com.fasterxml.jackson.databind.JsonNode) ReflectionTestUtils.getField(turn, "responseJson");
        assertThat(rendered.path("text").asText()).contains("제출 3/4명", "75.0%").doesNotContain("테스트 학생");
        assertThat(rendered.has("unsubmitted")).isFalse();

    }

    @Test
    void emptyExamResultsRenderAsUncalculableAverageNotGenericEmptyData() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-empty-exam", Instant.now().plusSeconds(60));
        conversation.updateContext(new ObjectMapper().createObjectNode().put("selectedExamId", 501L));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        ChatbotTurn turn = new ChatbotTurn(conversation, 41L, "request-empty-exam", "hash",
                "E0 평균은?", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        when(examService.getChatbotExamStatistics("tenant-a", 501L)).thenReturn(
                new ExamService.ChatbotExamStatisticsData(0, null, Map.of(), "2026-11-25T00:00:00Z"));

        var evidence = service.read(12L, 1, attempt,
                new ChatbotTurnService.ReadRequest(1, attempt, "exam_statistics",
                        Map.of(), "empty-exam"));
        service.complete(12L, new ChatbotTurnService.CompletionRequest(
                1, attempt, "completion-empty-exam", "completed", List.of(evidence.evidenceId()), "facts", null));

        var response = (com.fasterxml.jackson.databind.JsonNode) ReflectionTestUtils.getField(turn, "responseJson");
        assertThat(response.path("text").asText()).contains("응시 0명", "평균을 계산할 수 없습니다", "2026-11-25 09:00:00 KST");
    }

    @Test
    void examScoreUpperBoundIsExclusiveAndRecomputesOfficialPopulation() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-empty-exam", Instant.now().plusSeconds(60));
        conversation.updateContext(new ObjectMapper().createObjectNode().put("selectedExamId", 501L));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        ChatbotTurn turn = new ChatbotTurn(conversation, 41L, "request-empty-exam", "hash",
                "E0 평균은?", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        when(examService.getChatbotExamStatistics("tenant-a", 501L)).thenReturn(
                new ExamService.ChatbotExamStatisticsData(4, 75.0, Map.of(60, 1L, 70, 1L, 80, 1L, 90, 1L), "2026-11-25T00:00:00Z"));

        var evidence = service.read(12L, 1, attempt,
                new ChatbotTurnService.ReadRequest(1, attempt, "exam_statistics",
                        Map.of("filters", Map.of("scoreBelow", 80)), "empty-exam"));
        service.complete(12L, new ChatbotTurnService.CompletionRequest(
                1, attempt, "completion-empty-exam", "completed", List.of(evidence.evidenceId()), "facts", null));

        var response = (com.fasterxml.jackson.databind.JsonNode) ReflectionTestUtils.getField(turn, "responseJson");
        assertThat(response.path("text").asText()).contains("80점 미만", "응시 2명", "평균 65.00점", "60점 1명", "70점 1명");
    }

    @Test
    void emptyFilteredExamPopulationDoesNotReportZeroAverage() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-empty-exam", Instant.now().plusSeconds(60));
        conversation.updateContext(new ObjectMapper().createObjectNode().put("selectedExamId", 501L));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        ChatbotTurn turn = new ChatbotTurn(conversation, 41L, "request-empty-exam", "hash",
                "E0 평균은?", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        when(examService.getChatbotExamStatistics("tenant-a", 501L)).thenReturn(
                new ExamService.ChatbotExamStatisticsData(4, 75.0, Map.of(60, 1L, 70, 1L, 80, 1L, 90, 1L), "2026-11-25T00:00:00Z"));

        var evidence = service.read(12L, 1, attempt,
                new ChatbotTurnService.ReadRequest(1, attempt, "exam_statistics",
                        Map.of("filters", Map.of("scoreBelow", 0)), "empty-exam"));
        service.complete(12L, new ChatbotTurnService.CompletionRequest(
                1, attempt, "completion-empty-exam", "completed", List.of(evidence.evidenceId()), "facts", null));

        var response = (com.fasterxml.jackson.databind.JsonNode) ReflectionTestUtils.getField(turn, "responseJson");
        assertThat(response.path("text").asText()).contains("0점 미만", "응시 0명", "평균을 계산할 수 없습니다").doesNotContain("평균 0.0");
    }

    @Test
    void classScopeAndScoreBoundExcludeOtherClassesFromExamStatistics() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-empty-exam", Instant.now().plusSeconds(60));
        conversation.updateContext(new ObjectMapper().createObjectNode().put("selectedExamId", 501L));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        ChatbotTurn turn = new ChatbotTurn(conversation, 41L, "request-empty-exam", "hash",
                "E0 평균은?", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        when(examService.getChatbotExamStatistics("tenant-a", 501L)).thenReturn(
                new ExamService.ChatbotExamStatisticsData(4, 75.0, Map.of(60, 1L, 70, 1L, 80, 1L, 90, 1L), "2026-11-25T00:00:00Z"));

        var classData = new ClassService.ClassData(303L, "A반", 7L, 9L, null, null);
        when(classService.getAllClasses("tenant-a", 0, 50)).thenReturn(new ClassService.ClassListData(List.of(classData), 1, 0, 50));
        when(classService.getClass("tenant-a", 303L)).thenReturn(Optional.of(classData));
        when(classService.getEnrolledStudentIds("tenant-a", 7L, 303L)).thenReturn(List.of(101L, 102L, 103L));
        when(examService.getStudentGradesForAssignment("tenant-a", 501L)).thenReturn(List.of(
                new ExamService.StudentGradeData(1L, 101L, null, true, "A1", 60, 1, 0.0, null, "GRADED", null, "2026-11-25T00:00:00Z"),
                new ExamService.StudentGradeData(2L, 102L, null, true, "A2", 80, 2, 0.0, null, "GRADED", null, "2026-11-25T00:00:00Z"),
                new ExamService.StudentGradeData(3L, 103L, null, true, "A3", 100, 3, 0.0, null, "GRADED", null, "2026-11-25T00:00:00Z"),
                new ExamService.StudentGradeData(4L, 104L, null, true, "B1", 55, 4, 0.0, null, "GRADED", null, "2026-11-25T00:00:00Z")));
        var evidence = service.read(12L, 1, attempt,
                new ChatbotTurnService.ReadRequest(1, attempt, "exam_statistics",
                        Map.of("filters", Map.of("scoreBelow", 80, "classNames", "A반")), "empty-exam"));
        service.complete(12L, new ChatbotTurnService.CompletionRequest(
                1, attempt, "completion-empty-exam", "completed", List.of(evidence.evidenceId()), "facts", null));

        var response = (com.fasterxml.jackson.databind.JsonNode) ReflectionTestUtils.getField(turn, "responseJson");
        assertThat(response.path("text").asText()).contains("A반", "80점 미만", "응시 1명", "평균 60.00점", "60점 1명").doesNotContain("55점");
    }

    @Test
    void duplicateCandidateNamesRenderNumberedClassDiscriminators() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var conversation = new ChatbotConversation(41L, "candidate-labels", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        var turn = new ChatbotTurn(conversation, 41L, "candidate-request", "hash",
                "김민준 학생 찾아줘.", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        var evidence = new ChatbotTurnService.EvidenceResponse("candidate-evidence", "ambiguous", "complete",
                "authorized active students", Instant.now(), Map.of("candidates", List.of(
                        Map.of("handle", "opaque-a", "name", "김민준", "classNames", List.of("A반")),
                        Map.of("handle", "opaque-b", "name", "김민준", "classNames", List.of("B반")))));
        turn.replaceEvidence(new ObjectMapper().findAndRegisterModules().valueToTree(evidence));
        service.complete(12L, new ChatbotTurnService.CompletionRequest(
                1, attempt, "candidate-complete", "completed", List.of(evidence.evidenceId()), "facts", null));
        var response = (com.fasterxml.jackson.databind.JsonNode) ReflectionTestUtils.getField(turn, "responseJson");
        assertThat(response.path("text").asText()).contains("1번 김민준 (A반)", "2번 김민준 (B반)");
    }

    @Test
    void partialHttpFailureRendersStoredSuccessAndSeparatesUnconfirmedItem() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var conversation = new ChatbotConversation(41L, "candidate-labels", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        var turn = new ChatbotTurn(conversation, 41L, "candidate-request", "hash",
                "김민준 학생 찾아줘.", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        var evidence = new ChatbotTurnService.EvidenceResponse("candidate-evidence", "success", "complete",
                "current active students", Instant.now(), Map.of("count", 3));
        turn.replaceEvidence(new ObjectMapper().findAndRegisterModules().valueToTree(evidence));
        service.complete(12L, new ChatbotTurnService.CompletionRequest(
                1, attempt, "candidate-complete", "completed", List.of(evidence.evidenceId()), "unavailable", "failed:assignment_submission_statistics"));
        var response = (com.fasterxml.jackson.databind.JsonNode) ReflectionTestUtils.getField(turn, "responseJson");
        assertThat(response.path("text").asText()).contains("활성 학생 3명", "과제 제출 현황 조회에 실패").doesNotContain("0명");
        assertThat(response.path("templateCode").asText()).isEqualTo("unavailable");
    }

    @Test
    void emptyAssignmentRosterShowsZeroOverZeroWithoutInventingPercentage() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var conversation = new ChatbotConversation(41L, "candidate-labels", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        var turn = new ChatbotTurn(conversation, 41L, "candidate-request", "hash",
                "김민준 학생 찾아줘.", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(attempts.lock(12L)).thenReturn(turn);
        var evidence = new ChatbotTurnService.EvidenceResponse("candidate-evidence", "empty", "complete",
                "assignment recipient roster", Instant.now(), Map.of("recipientCount", 0, "submittedCount", 0, "unsubmitted", List.of()));
        turn.replaceEvidence(new ObjectMapper().findAndRegisterModules().valueToTree(evidence));
        service.complete(12L, new ChatbotTurnService.CompletionRequest(
                1, attempt, "candidate-complete", "completed", List.of(evidence.evidenceId()), "facts", null));
        var response = (com.fasterxml.jackson.databind.JsonNode) ReflectionTestUtils.getField(turn, "responseJson");
        assertThat(response.path("text").asText()).contains("제출 0/0명", "제출률을 계산할 수 없습니다").doesNotContain("0.0%");
    }

    @Test
    void failedTurnRetryReusesTurnAndIsIdempotent() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        ChatbotConversation conversation = new ChatbotConversation(
                41L, "creation-5", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        ChatbotTurn turn = new ChatbotTurn(conversation, 41L, "request-5", "hash",
                "시험 평균을 알려줘.", null, Instant.now().plusSeconds(30));
        ReflectionTestUtils.setField(turn, "id", 14L);
        ReflectionTestUtils.setField(turn, "status", ChatbotTurn.Status.FAILED);
        ReflectionTestUtils.setField(turn, "generation", 2);
        ReflectionTestUtils.setField(turn, "finishedAt", Instant.now());
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L)).thenReturn(Optional.of(conversation));
        when(turns.findByIdForUpdate(14L)).thenReturn(Optional.of(turn));

        when(turns.findLatestInteractive(3L, 41L)).thenReturn(Optional.of(turn));

        var first = service.retryTurn(3L, 14L, "retry-key-1");
        var duplicate = service.retryTurn(3L, 14L, "retry-key-1");

        assertThat(first.status()).isEqualTo("PENDING");
        assertThat(first.generation()).isEqualTo(3);
        assertThat(duplicate.duplicate()).isTrue();
        verify(outbox).save(any(ChatbotOutbox.class));
    }

    @Test
    void retryAcquiresOwnerAdmissionBeforeLockingTheConversation() {
        var failed = failedTurnForRetry();
        when(turns.findLatestInteractive(3L, 41L)).thenReturn(Optional.of(failed));

        service.retryTurn(3L, 14L, "retry-key");

        var lockOrder = inOrder(turns, conversations);
        lockOrder.verify(turns).lockAdmission(7L, 41L);
        lockOrder.verify(conversations).findByIdAndOwnerIdForUpdate(3L, 41L);
        lockOrder.verify(turns).findByIdForUpdate(14L);
    }

    @Test
    void retryRejectsAnOlderFailedTurnEvenWhenTheNewerTurnIsComplete() {
        var failed = failedTurnForRetry();
        var newer = new ChatbotTurn(failed.getConversation(), 41L, "newer", "hash", "최근 질문",
                null, Instant.now().plusSeconds(30));
        ReflectionTestUtils.setField(newer, "id", 15L);
        newer.complete(new ObjectMapper().createObjectNode(), Instant.now());
        when(turns.findLatestInteractive(3L, 41L)).thenReturn(Optional.of(newer));

        assertConflict(() -> service.retryTurn(3L, 14L, "retry-key"));
        verify(outbox, never()).save(any());
    }

    @Test
    void retryRejectsAnotherActiveTurnInTheConversation() {
        failedTurnForRetry();
        when(turns.existsByConversationIdAndStatusIn(3L, List.of(ChatbotTurn.Status.PENDING, ChatbotTurn.Status.PROCESSING)))
                .thenReturn(true);

        assertConflict(() -> service.retryTurn(3L, 14L, "retry-key"));
        verify(outbox, never()).save(any());
    }

    @Test
    void retryDistinguishesAnExistingKeyFromANewRequest() {
        var failed = failedTurnForRetry();
        failed.explicitRetry("original-retry", Instant.now().plusSeconds(45));

        assertThat(service.retryTurn(3L, 14L, "original-retry").duplicate()).isTrue();
        assertConflict(() -> service.retryTurn(3L, 14L, "new-retry"));
        verify(outbox, never()).save(any());
    }

    private ChatbotTurn failedTurnForRetry() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var conversation = new ChatbotConversation(41L, "retry-conversation", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        var turn = new ChatbotTurn(conversation, 41L, "original-request", "hash", "이전 질문",
                null, Instant.now().plusSeconds(30));
        ReflectionTestUtils.setField(turn, "id", 14L);
        turn.failPermanently(Instant.now());
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L)).thenReturn(Optional.of(conversation));
        when(turns.findByIdForUpdate(14L)).thenReturn(Optional.of(turn));
        return turn;
    }

    private static void assertConflict(Runnable operation) {
        assertThatThrownBy(operation::run)
                .isInstanceOfSatisfying(AiException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(AiErrorCode.CONVERSATION_STATE_CONFLICT));
    }

    @Test
    void creationReturnsTheConversationForTheSameKeyWithoutInsertingAgain() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var conversation = conversation(3L, Instant.now().plusSeconds(60));
        when(conversations.findByOwnerIdAndCreationKey(41L, "key")).thenReturn(Optional.of(conversation));
        assertThat(service.createConversation("key").conversationId()).isEqualTo(3L);
        verify(conversations, never()).saveAndFlush(any());
    }

    @Test
    void inputValidationChecksTheKeyBeforeCreatingOrRetryingATurn() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        for (String key : new String[]{null, " ", "x".repeat(129)}) {
            assertCode(() -> service.createConversation(key), AiErrorCode.CHATBOT_REQUEST_INVALID);
            assertCode(() -> service.createTurn(3L, key, "질문", null), AiErrorCode.CHATBOT_REQUEST_INVALID);
            assertCode(() -> service.retryTurn(3L, 12L, key), AiErrorCode.CHATBOT_REQUEST_INVALID);
        }
        assertCode(() -> service.createTurn(3L, "key", null, null), AiErrorCode.CHATBOT_REQUEST_INVALID);
        assertCode(() -> service.createTurn(3L, "key", "x".repeat(2001), null), AiErrorCode.CHATBOT_REQUEST_INVALID);
        verify(outbox, never()).save(any());
    }

    @Test
    void aFormerStaffMemberCannotReadConversationDetailsOrHistory() {
        assertCode(() -> service.listConversations(0, 20), AiErrorCode.SEMANTIC_ACCESS_DENIED);
        assertCode(() -> service.getConversation(3L), AiErrorCode.SEMANTIC_ACCESS_DENIED);
        assertCode(() -> service.listTurns(3L, 0, 20), AiErrorCode.SEMANTIC_ACCESS_DENIED);
        assertCode(() -> service.deleteConversation(3L), AiErrorCode.SEMANTIC_ACCESS_DENIED);
        assertCode(() -> service.createTurn(3L, "key", "질문", null), AiErrorCode.SEMANTIC_ACCESS_DENIED);
        assertCode(() -> service.retryTurn(3L, 12L, "key"), AiErrorCode.SEMANTIC_ACCESS_DENIED);
    }

    @Test
    void historyAuthorizesSemanticAnswersInOneBatchAndKeepsPendingTurns() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var conversation = conversation(3L, Instant.now().plusSeconds(60));
        when(conversations.findByIdAndOwnerId(3L, 41L)).thenReturn(Optional.of(conversation));
        assertThat(service.getConversation(3L).conversationId()).isEqualTo(3L);

        var visible = historyTurn(conversation, 12L, "허용된 답변");
        var restricted = historyTurn(conversation, 13L, "제한된 답변");
        var pending = historyTurn(conversation, 14L, null);
        when(turns.findAllByConversationIdOrderByCreatedAtDesc(org.mockito.ArgumentMatchers.eq(3L), any()))
                .thenReturn(PageResult.slice(List.of(pending, restricted, visible), PageQuery.unpaged(List.of())));
        when(semanticExecution.visibleHistoryTurnIds(List.of(restricted, visible), 41L)).thenReturn(java.util.Set.of(12L));

        var page = service.listTurns(3L, 0, 20);
        assertThat(page.items()).extracting(ChatbotTurnService.TurnResponse::turnId).containsExactly(14L, 13L, 12L);
        assertThat(page.items().get(0).response()).isNull();
        assertThat(page.items().get(1).response().path("templateCode").asText()).isEqualTo("limited");
        assertThat(page.items().get(2).response().path("text").asText()).isEqualTo("허용된 답변");
        verify(semanticExecution).visibleHistoryTurnIds(List.of(restricted, visible), 41L);
    }

    @Test
    void rejectsExpiredAndUnownedConversationsBeforeReadingHistory() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(conversations.findByIdAndOwnerId(3L, 41L))
                .thenReturn(Optional.of(conversation(3L, Instant.now().minusSeconds(1))));
        assertCode(() -> service.getConversation(3L), AiErrorCode.CONVERSATION_NOT_FOUND);
        assertCode(() -> service.listTurns(4L, 0, 20), AiErrorCode.CONVERSATION_NOT_FOUND);
        assertCode(() -> service.listTurns(3L, -1, 20), AiErrorCode.CHATBOT_REQUEST_INVALID);
        assertCode(() -> service.listTurns(3L, 0, 0), AiErrorCode.CHATBOT_REQUEST_INVALID);
        assertCode(() -> service.listTurns(3L, 0, 51), AiErrorCode.CHATBOT_REQUEST_INVALID);
        verify(turns, never()).findAllByConversationIdOrderByCreatedAtDesc(any(), any());
    }

    @Test
    void requestRateAndActiveQuotaBlockNewTurnsWithoutWritingOutbox() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L))
                .thenReturn(Optional.of(conversation(3L, Instant.now().plusSeconds(60))));
        when(turns.countByOwnerIdAndCreatedAtAfter(org.mockito.ArgumentMatchers.eq(41L), any())).thenReturn(6L, 0L);
        assertCode(() -> service.createTurn(3L, "key-1", "질문", null), AiErrorCode.CHATBOT_REQUEST_LIMIT);
        when(turns.countByOwnerIdAndStatusIn(org.mockito.ArgumentMatchers.eq(41L), any())).thenReturn(2L);
        assertCode(() -> service.createTurn(3L, "key-2", "질문", null), AiErrorCode.CHATBOT_REQUEST_LIMIT);
        verify(outbox, never()).save(any());
    }

    @Test
    void aDifferentMessageCannotReuseAnAcceptedTurnKey() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var conversation = conversation(3L, Instant.now().plusSeconds(60));
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L)).thenReturn(Optional.of(conversation));
        when(turns.findByConversationIdAndIdempotencyKey(3L, "key"))
                .thenReturn(Optional.of(historyTurn(conversation, 12L, null)));
        assertCode(() -> service.createTurn(3L, "key", "다른 질문", null), AiErrorCode.CONVERSATION_STATE_CONFLICT);
        verify(outbox, never()).save(any());
    }

    @Test
    void retryRejectsNonFailedAndExhaustedTurns() {
        var turn = failedTurnForRetry();
        turn.complete(new ObjectMapper().createObjectNode(), Instant.now());
        assertConflict(() -> service.retryTurn(3L, 14L, "key"));
        turn.failPermanently(Instant.now());
        ReflectionTestUtils.setField(turn, "generation", 3);
        assertConflict(() -> service.retryTurn(3L, 14L, "key"));
        verify(outbox, never()).save(any());
    }

    @Test
    void workerClaimSeparatesMissingEventsStaleGenerationsAndActiveLeases() {
        var conversation = conversation(3L, Instant.now().plusSeconds(60));
        var turn = historyTurn(conversation, 12L, null);
        when(attempts.lock(12L)).thenReturn(turn);
        var wrongEvent = UUID.randomUUID();
        assertThat(service.claimAttempt(12L, wrongEvent, 1).status()).isEqualTo("stale_generation");

        var oldEvent = UUID.randomUUID();
        when(outbox.findByEventIdAndTurnId(oldEvent, 12L)).thenReturn(Optional.of(
                new ChatbotOutbox(turn, 1, oldEvent, new ObjectMapper().createObjectNode())));
        turn.scheduleRetry(Instant.now().plusSeconds(45));
        assertThat(service.claimAttempt(12L, oldEvent, 1).status()).isEqualTo("stale_generation");

        var event = UUID.randomUUID();
        when(outbox.findByEventIdAndTurnId(event, 12L)).thenReturn(Optional.of(
                new ChatbotOutbox(turn, 2, event, new ObjectMapper().createObjectNode())));
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var now = Instant.now();
        var originalToken = turn.claim(now, now.plusSeconds(30));
        assertThat(service.claimAttempt(12L, event, 2).status()).isEqualTo("already_claimed");
        assertThat(turn.getAttemptToken()).isEqualTo(originalToken);

        ReflectionTestUtils.setField(turn, "deadlineAt", now.minusSeconds(1));
        assertThat(service.claimAttempt(12L, event, 2).status()).isEqualTo("expired");
        assertThat(turn.status()).isEqualTo(ChatbotTurn.Status.FAILED);
    }

    @Test
    void bookingAClaimDoesNotExposeEvidenceToAnInvalidAttemptToken() {
        var conversation = conversation(3L, Instant.now().plusSeconds(60));
        var turn = historyTurn(conversation, 12L, null);
        var now = Instant.now();
        turn.claim(now, now.plusSeconds(15));
        when(attempts.lock(12L)).thenReturn(turn);
        var request = new ChatbotTurnService.ReadRequest(1, "wrong", "active_student_count", Map.of(), "lookup");
        assertThat(service.read(12L, 1, "wrong", request).outcome()).isEqualTo("denied");
        verify(students, never()).countActiveStudents(any());
    }

    @Test
    void deletesOnlyAConversationFoundForTheCurrentOwner() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        assertCode(() -> service.deleteConversation(3L), AiErrorCode.CONVERSATION_NOT_FOUND);
        verify(conversations, never()).delete(any());
    }

    @Test
    void invalidContextVersionCannotReplaceACommittedDraft() {
        var conversation = conversation(3L, Instant.now().plusSeconds(60));
        var json = new ObjectMapper().createObjectNode().put("test", true);
        conversation.commitContext(json, 3);
        assertThatThrownBy(() -> conversation.commitContext(new ObjectMapper().createObjectNode(), 3))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(conversation.getContextJson()).isEqualTo(json);
    }

    @Test
    void anInstructorCannotRecoverAnOwnerReportReceiptFromHistory() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        when(staffService.findActiveStaffIdByUserId("tenant-a", 41L)).thenReturn(Optional.of(9L));
        var conversation = conversation(3L, Instant.now().plusSeconds(60));
        var turn = historyTurn(conversation, 12L, null);
        turn.complete(new ObjectMapper().createObjectNode().put("templateCode", "report_job_accepted")
                .put("jobId", 91), Instant.now());
        when(turns.findById(12L)).thenReturn(Optional.of(turn));
        var response = service.getTurn(3L, 12L).response();
        assertThat(response.path("templateCode").asText()).isEqualTo("limited");
        assertThat(response.has("jobId")).isFalse();
    }

    private static ChatbotConversation conversation(long id, Instant expiresAt) {
        var conversation = new ChatbotConversation(41L, "key", expiresAt);
        ReflectionTestUtils.setField(conversation, "id", id);
        return conversation;
    }

    private static ChatbotTurn historyTurn(ChatbotConversation conversation, long id, String text) {
        var turn = new ChatbotTurn(conversation, 41L, "turn-" + id, "hash", "질문",
                null, Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(turn, "id", id);
        if (text != null) {
            turn.complete(new ObjectMapper().createObjectNode().put("semanticVersion", 2).put("text", text), Instant.now());
        }
        return turn;
    }

    private static void assertCode(Runnable operation, AiErrorCode code) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(AiException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(code));
    }

    @Test void newTurnUsesTheAgreedFortyFiveSecondServerDeadline() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var conversation=new ChatbotConversation(41L,"deadline-fixture",Instant.now().plusSeconds(3600));
        ReflectionTestUtils.setField(conversation,"id",3L);
        when(conversations.findByIdAndOwnerIdForUpdate(3L,41L)).thenReturn(Optional.of(conversation));
        when(turns.saveAndFlush(any())).thenAnswer(call -> {
            ChatbotTurn saved=call.getArgument(0);
            ReflectionTestUtils.setField(saved,"id",12L);return saved;
        });
        var started=Instant.now();
        service.createTurn(3L,"deadline-turn","조회 요청",null);
        var saved=ArgumentCaptor.forClass(ChatbotTurn.class);
        verify(turns).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getDeadlineAt()).isBetween(started.plusSeconds(45),Instant.now().plusSeconds(45));
    }
    @Test void claimLeaseLeavesCallbackMarginBeyondTheTwelveSecondWorkerBudget() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var mapper=new ObjectMapper();
        var conversation=new ChatbotConversation(41L,"lease-fixture",Instant.now().plusSeconds(3600));
        var turn=new ChatbotTurn(conversation,41L,"lease-turn","fingerprint","조회 요청",null,Instant.now().plusSeconds(45));
        var event=java.util.UUID.randomUUID();
        when(attempts.lock(12L)).thenReturn(turn);
        when(outbox.findByEventIdAndTurnId(event,12L)).thenReturn(Optional.of(new ChatbotOutbox(turn,1,event,mapper.createObjectNode())));
        var started=Instant.now();
        assertThat(service.claim(12L,event,1).claimStatus()).isEqualTo("claimed");
        assertThat(turn.getLeaseUntil()).isBetween(started.plusSeconds(15),Instant.now().plusSeconds(15));
    }
    @Test void expiredWorkerFailureCannotReviveTheTurnEvenForAnActiveOwner() {
        var now=Instant.now();var conversation=new ChatbotConversation(41L,"late-failure",now.plusSeconds(3600));
        var turn=new ChatbotTurn(conversation,41L,"late-failure","hash","question",null,now.minusSeconds(1));
        ReflectionTestUtils.setField(turn,"id",12L);turn.claim(now.minusSeconds(30),now.plusSeconds(15));
        var event=java.util.UUID.randomUUID();
        when(attempts.lock(12L)).thenReturn(turn);
        when(outbox.findByEventIdAndTurnId(event,12L)).thenReturn(Optional.of(new ChatbotOutbox(turn,1,event,new ObjectMapper().createObjectNode())));
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var result=service.fail(12L,event,1);
        assertThat(result.status()).isEqualTo("failed");assertThat(turn.getStatus()).isEqualTo("FAILED");
        assertThat(turn.getDeadlineAt()).isEqualTo(now.minusSeconds(1));verify(outbox,never()).save(any());
    }

    @Test void publicSelectionPersistsTheSamePrivateReceiptWithoutChangingTheOriginalInput() {
        when(authService.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var mapper=new ObjectMapper().findAndRegisterModules();
        var conversation=new ChatbotConversation(41L,"selection-receipt",Instant.now().plusSeconds(3600));
        conversation.updateContext(mapper.createObjectNode().set("semanticV2",mapper.createObjectNode()));
        when(conversations.findByIdAndOwnerIdForUpdate(3L,41L)).thenReturn(Optional.of(conversation));
        var query=new com.lumie.ai.application.dto.request.SemanticQuery.FindExam(new com.lumie.ai.application.dto.request.SemanticQuery.Target("E1",false));
        var slot=new com.lumie.ai.application.dto.response.SemanticConversationState.PendingSlot(0,com.lumie.ai.application.dto.response.SemanticConversationState.Slot.EXAM,0);
        var resource=new com.lumie.ai.application.dto.response.SemanticConversationState.Resource(com.lumie.ai.application.dto.response.SemanticConversationState.Kind.EXAM,21,"E1",List.of());
        var receipt=new com.lumie.ai.application.dto.SemanticSelectionReceipt(1,java.util.UUID.randomUUID(),java.util.UUID.randomUUID(),2,3,"opaque-handle",query,
                new com.lumie.ai.application.dto.response.SemanticConversationState.Binding(slot,resource));
        when(semanticExecution.selectCandidate(conversation,41L,"opaque-handle")).thenReturn(receipt);
        when(turns.saveAndFlush(any())).thenAnswer(call -> {
            ChatbotTurn value=call.getArgument(0);ReflectionTestUtils.setField(value,"id",12L);return value;
        });
        service.createTurn(3L,"selection-key","B반 학생","opaque-handle");
        var saved=ArgumentCaptor.forClass(ChatbotTurn.class);verify(turns).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getSelectionReceiptJson()).isEqualTo(mapper.valueToTree(receipt));
        assertThat(saved.getValue().getSelectionHandle()).isEqualTo("opaque-handle");
    }

}
