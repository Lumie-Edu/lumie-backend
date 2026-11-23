package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.adapter.out.persistence.AcademyAssistantConversationJpaRepository;
import com.lumie.ai.adapter.out.persistence.AcademyAssistantOutboxJpaRepository;
import com.lumie.ai.adapter.out.persistence.AcademyAssistantTurnJpaRepository;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantOutbox;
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
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AcademyAssistantTurnServiceTest {

    @Mock private AcademyAssistantConversationJpaRepository conversations;
    @Mock private AcademyAssistantTurnJpaRepository turns;
    @Mock private AcademyAssistantOutboxJpaRepository outbox;
    @Mock private AuthService authService;
    @Mock private StudentService students;
    @Mock private StaffService staffService;
    @Mock private ClassService classService;
    @Mock private ExamService examService;
    @Mock private AssignmentService assignmentService;

    private AcademyAssistantTurnService service;

    @BeforeEach
    void setUp() {
        service = new AcademyAssistantTurnService(conversations, turns, outbox,
                new ObjectMapper().findAndRegisterModules(), authService, students, staffService,
                classService, examService, assignmentService);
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
    void rejectsBlankMessageBeforeCreatingTurnOrOutbox() {
        assertThatThrownBy(() -> service.createTurn(3L, "request-1", "   ", null))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        verify(conversations, never()).findByIdAndOwnerId(any(), any());
        verify(turns, never()).saveAndFlush(any());
        verify(outbox, never()).save(any());
    }

    @Test
    void persistsTurnAndOutboxWithTenantScopedMinimalEvent() throws Exception {
        when(authService.getUserRoles(java.util.List.of(41L))).thenReturn(java.util.Map.of(41L, "OWNER"));
        AcademyAssistantConversation conversation = new AcademyAssistantConversation(
                41L, "creation-1", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L)).thenReturn(Optional.of(conversation));
        when(turns.findByConversationIdAndIdempotencyKey(3L, "request-1"))
                .thenReturn(Optional.empty());
        when(turns.existsByConversationIdAndStatusIn(3L, java.util.List.of("PENDING", "PROCESSING")))
                .thenReturn(false);
        when(turns.saveAndFlush(any(AcademyAssistantTurn.class))).thenAnswer(invocation -> {
            AcademyAssistantTurn turn = invocation.getArgument(0);
            ReflectionTestUtils.setField(turn, "id", 12L);
            ReflectionTestUtils.setField(turn, "userMessageId", 120L);
            ReflectionTestUtils.setField(turn, "assistantMessageId", 121L);
            return turn;
        });

        AcademyAssistantTurnService.TurnResponse response = service.createTurn(
                3L, "request-1", "현재 활성 학생 수는?", null);

        assertThat(response.status()).isEqualTo("PENDING");
        assertThat(response.turnId()).isEqualTo(12L);
        ArgumentCaptor<AcademyAssistantOutbox> eventCaptor = ArgumentCaptor.forClass(AcademyAssistantOutbox.class);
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
        when(authService.getUserRoles(java.util.List.of(41L))).thenReturn(java.util.Map.of(41L, "OWNER"));
        AcademyAssistantConversation conversation = new AcademyAssistantConversation(
                41L, "creation-2", Instant.now().plusSeconds(60));
        conversation.updateContext(new ObjectMapper().readTree("""
                {"lastOperation":"resolve_exam","selectionTarget":"exam","candidates":[{"handle":"handle-42","name":"수학 1회"}],"candidateMappings":[{"handle":"handle-42","resourceId":42,"resourceType":"exam","name":"수학 1회"}]}
                """));
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L)).thenReturn(Optional.of(conversation));

        assertThatThrownBy(() -> service.createTurn(3L, "request-2", "다른 시험을 보여줘", "handle-43"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        verify(turns, never()).saveAndFlush(any());
        verify(outbox, never()).save(any());
    }

    @Test
    void selectingAnExamCandidateStoresOnlyTheChosenScopedReference() throws Exception {
        when(authService.getUserRoles(java.util.List.of(41L))).thenReturn(java.util.Map.of(41L, "OWNER"));
        AcademyAssistantConversation conversation = new AcademyAssistantConversation(
                41L, "creation-3", Instant.now().plusSeconds(60));
        conversation.updateContext(new ObjectMapper().readTree("""
                {"lastOperation":"resolve_exam","selectionTarget":"exam","candidates":[{"handle":"handle-42","name":"수학 1회"}],"candidateMappings":[{"handle":"handle-42","resourceId":42,"resourceType":"exam","name":"수학 1회"}]}
                """));
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L)).thenReturn(Optional.of(conversation));
        AtomicReference<AcademyAssistantTurn> savedTurn = new AtomicReference<>();
        when(turns.findByConversationIdAndIdempotencyKey(3L, "request-3"))
                .thenAnswer(invocation -> Optional.ofNullable(savedTurn.get()));
        when(turns.existsByConversationIdAndStatusIn(3L, java.util.List.of("PENDING", "PROCESSING")))
                .thenReturn(false);
        when(turns.saveAndFlush(any(AcademyAssistantTurn.class))).thenAnswer(invocation -> {
            AcademyAssistantTurn turn = invocation.getArgument(0);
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
        verify(outbox).save(any(AcademyAssistantOutbox.class));
    }

    @Test
    void activeStudentCountReturnsOnlyTheOfficialAggregateProjection() {
        when(authService.getUserRoles(java.util.List.of(41L))).thenReturn(java.util.Map.of(41L, "OWNER"));
        AcademyAssistantConversation conversation = new AcademyAssistantConversation(
                41L, "creation-4", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        AcademyAssistantTurn turn = new AcademyAssistantTurn(conversation, 41L, "request-4", "hash",
                "활성 학생 수는?", null, Instant.now().plusSeconds(30));
        String attempt = turn.claim(Instant.now(), Instant.now().plusSeconds(12));
        ReflectionTestUtils.setField(turn, "id", 12L);
        when(turns.findByIdForUpdate(12L)).thenReturn(Optional.of(turn));
        when(students.countActiveStudents("tenant-a")).thenReturn(3L);

        var result = service.read(12L, 1, attempt,
                new AcademyAssistantTurnService.ReadRequest(1, attempt, "active_student_count", java.util.Map.of(), "lookup-1"));

        assertThat(result.outcome()).isEqualTo("success");
        assertThat(result.data()).containsEntry("count", 3L);
        assertThat(result.data()).doesNotContainKey("students");
    }

    @Test
    void failedTurnRetryReusesTurnAndIsIdempotent() {
        when(authService.getUserRoles(java.util.List.of(41L))).thenReturn(java.util.Map.of(41L, "OWNER"));
        AcademyAssistantConversation conversation = new AcademyAssistantConversation(
                41L, "creation-5", Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(conversation, "id", 3L);
        AcademyAssistantTurn turn = new AcademyAssistantTurn(conversation, 41L, "request-5", "hash",
                "시험 평균을 알려줘.", null, Instant.now().plusSeconds(30));
        ReflectionTestUtils.setField(turn, "id", 14L);
        ReflectionTestUtils.setField(turn, "status", "FAILED");
        ReflectionTestUtils.setField(turn, "generation", 2);
        ReflectionTestUtils.setField(turn, "finishedAt", Instant.now());
        when(conversations.findByIdAndOwnerIdForUpdate(3L, 41L)).thenReturn(Optional.of(conversation));
        when(turns.findByIdForUpdate(14L)).thenReturn(Optional.of(turn));

        var first = service.retryTurn(3L, 14L, "retry-key-1");
        var duplicate = service.retryTurn(3L, 14L, "retry-key-1");

        assertThat(first.status()).isEqualTo("PENDING");
        assertThat(first.generation()).isEqualTo(3);
        assertThat(duplicate.duplicate()).isTrue();
        verify(outbox).save(any(AcademyAssistantOutbox.class));
    }
}
