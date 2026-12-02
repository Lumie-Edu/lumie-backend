package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassEnrollmentPreview;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticConversationState.ReferenceTask;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.CompletionKind;
import com.lumie.ai.application.dto.response.SemanticExecution.OutputDocument;
import com.lumie.ai.application.dto.response.SemanticExecution.OutputNotice;
import com.lumie.ai.application.dto.response.SemanticExecution.OutputScope;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassEnrollmentApproval;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassEnrollmentEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassEnrollmentOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.EnrollmentTarget;
import com.lumie.ai.application.port.out.ChatbotConversationPersistencePort;
import com.lumie.ai.application.port.out.ChatbotTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.classroom.api.ClassEnrollmentApprovalService;
import com.lumie.classroom.api.ClassEnrollmentApprovalService.ClassTarget;
import com.lumie.common.auth.Role;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.student.api.StudentService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatbotClassEnrollmentConfirmationTest {
    private static final long CONVERSATION = 20L;
    private static final long OWNER = 12L;
    private static final long STUDENT = 60L;
    private static final long ACCOUNT = 30L;
    private static final long VERSION = 5L;
    private static final String POPULATION = "class_enrollment_preview";
    private final UUID previewId = UUID.randomUUID();
    private final UUID planId = UUID.randomUUID();
    private final Instant now = Instant.now();
    private final ObjectMapper mapper = new ObjectMapper();
    private final AccessScope scope = new AccessScope(90, OWNER, "OWNER", List.of(), List.of(), true);
    private final ChatbotConversation conversation =
            new ChatbotConversation(OWNER, "fixture", now.plusSeconds(3600));
    private final ChatbotTurn latest =
            new ChatbotTurn(conversation, OWNER, "preview", "0".repeat(64), "미리보기", null, now);
    private final ChatbotConversationPersistencePort conversations = mock(ChatbotConversationPersistencePort.class);
    private final ChatbotTurnPersistencePort turns = mock(ChatbotTurnPersistencePort.class);
    private final SemanticAuthorizationService authorization = mock(SemanticAuthorizationService.class);
    private final SemanticStateStore states = mock(SemanticStateStore.class);
    private final SemanticEvidenceStore evidence = mock(SemanticEvidenceStore.class);
    private final ClassEnrollmentTargets targets = mock(ClassEnrollmentTargets.class);
    private final StudentService students = mock(StudentService.class);
    private final ClassEnrollmentApprovalService classes = mock(ClassEnrollmentApprovalService.class);
    private final ClassEnrollmentPreview query = new ClassEnrollmentPreview("S5", "A반");
    private final ClassTarget classroom = new ClassTarget(70L, VERSION, "A반");
    private final EnrollmentTarget target = new EnrollmentTarget(ACCOUNT, STUDENT, classroom);
    private final ChatbotClassEnrollmentConfirmation service = new ChatbotClassEnrollmentConfirmation(
            conversations, turns, authorization, states, evidence, targets, students, classes, mapper);

    @BeforeEach
    void setup() {
        UserContextHolder.setUserId(OWNER);
        UserContextHolder.setUserRole(Role.OWNER);
        ReflectionTestUtils.setField(conversation, "id", CONVERSATION);
        when(authorization.currentPrincipal(OWNER)).thenReturn(scope);
        when(conversations.findByIdAndOwnerIdForUpdate(CONVERSATION, OWNER)).thenReturn(Optional.of(conversation));
        when(turns.findLatestInteractive(CONVERSATION, OWNER)).thenReturn(Optional.of(latest));
        latest.complete(mapper.createObjectNode().put("templateCode", "facts"), now);
        var plan = new ResolvedPlan(planId, 0, query, List.of(), POPULATION, scope.stamp());
        var completed = new SemanticConversationState(2, VERSION, Phase.COMPLETED, UUID.randomUUID(),
                List.of(query), List.of(), List.of(), null, null, List.of(plan), List.of(plan),
                ReferenceTask.empty(), Scope.CURRENT);
        when(states.load(conversation)).thenReturn(new SemanticStateStore.Loaded(completed, SemanticStateStore.LoadStatus.READY));
        var approval = new ClassEnrollmentApproval(previewId, plan.id(), target);
        var outputScope = new OutputScope(new ClassEnrollmentPreview(null, null), POPULATION, List.of(), scope, now, true, 2, null, approval, null, null);
        when(evidence.loadOutput(latest)).thenReturn(Optional.of(new OutputDocument(2, "output_authorization", 1,
                "0".repeat(64), CompletionKind.READ, "fixture", "0".repeat(64), List.of(outputScope), List.of())));
    }

    @AfterEach
    void clearActor() {
        UserContextHolder.clear();
    }

    @Test
    void expiredOrDifferentPreviewNeverReachesClass() {
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "request", UUID.randomUUID()))
                .isInstanceOf(AiException.class);
        latest.complete(latest.getResponseJson(), now.minusSeconds(601));
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "request", previewId)).isInstanceOf(AiException.class);
        verifyNoInteractions(targets, students, classes);
    }

    @Test
    void rejectsReassignedStudentAndChangedClassVersion() {
        var wrongStudent = new EnrollmentTarget(ACCOUNT + 1, STUDENT + 1, classroom);
        var changedClass = new EnrollmentTarget(ACCOUNT, STUDENT, new ClassTarget(70L, VERSION + 1, "A반"));
        when(targets.resolve(query)).thenReturn(ready(wrongStudent), ready(changedClass));

        assertThatThrownBy(() -> service.confirm(CONVERSATION, "first", previewId)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "second", previewId)).isInstanceOf(AiException.class);
        verifyNoInteractions(students, classes);
    }

    @Test
    void rechecksActiveStudentUnderLockBeforeCallingClass() {
        when(targets.resolve(query)).thenReturn(ready(target));
        when(students.lockActiveStudentAccountLink(STUDENT, ACCOUNT)).thenReturn(false);

        assertThatThrownBy(() -> service.confirm(CONVERSATION, "request", previewId)).isInstanceOf(AiException.class);
        verify(students).lockActiveStudentAccountLink(STUDENT, ACCOUNT);
        verifyNoInteractions(classes);
    }

    @Test
    void leavesNoReceiptWhenClassRejectsTheConfirmedTarget() {
        when(targets.resolve(query)).thenReturn(ready(target));
        when(students.lockActiveStudentAccountLink(STUDENT, ACCOUNT)).thenReturn(true);
        when(classes.enrollConfirmed(classroom, STUDENT)).thenReturn(false);

        assertThatThrownBy(() -> service.confirm(CONVERSATION, "request", previewId)).isInstanceOf(AiException.class);
        verify(classes).enrollConfirmed(classroom, STUDENT);
        verify(turns, never()).saveAndFlush(any());
    }

    @Test
    void approvedChangeReturnsOneReceiptAndCannotBeRepeatedOrReassigned() {
        when(targets.resolve(query)).thenReturn(ready(target));
        when(students.lockActiveStudentAccountLink(STUDENT, ACCOUNT)).thenReturn(true);
        when(classes.enrollConfirmed(classroom, STUDENT)).thenReturn(true);
        var receipt = new java.util.concurrent.atomic.AtomicReference<ChatbotTurn>();
        when(turns.findByConversationIdAndIdempotencyKey(CONVERSATION, "confirmed"))
                .thenAnswer(call -> Optional.ofNullable(receipt.get()));
        when(turns.saveAndFlush(any())).thenAnswer(call -> {
            ChatbotTurn saved = call.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 101L);
            receipt.set(saved);
            return saved;
        });

        var approved = service.confirm(CONVERSATION, "confirmed", previewId);
        assertThat(approved.turnId()).isEqualTo(101L);
        assertThat(approved.duplicate()).isFalse();
        assertThat(approved.response().path("templateCode").asText()).isEqualTo("class_enrollment_confirmed");
        verify(states).write(conversation, VERSION, SemanticConversationState.empty(VERSION));

        var replay = service.confirm(CONVERSATION, "confirmed", previewId);
        assertThat(replay.duplicate()).isTrue();
        assertThat(replay.response()).isEqualTo(approved.response());
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "confirmed", UUID.randomUUID()))
                .isInstanceOf(AiException.class);
        UserContextHolder.setUserRole(Role.INSTRUCTOR);
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "confirmed", previewId))
                .isInstanceOf(AiException.class);
        var ordered = org.mockito.Mockito.inOrder(students, classes, turns);
        ordered.verify(students).lockActiveStudentAccountLink(STUDENT, ACCOUNT);
        ordered.verify(classes).enrollConfirmed(classroom, STUDENT);
        ordered.verify(turns).saveAndFlush(any());
        verify(turns).saveAndFlush(any());
    }

    @Test
    void proofMustStillBelongToALiveOwnedConversation() {
        conversation.renewExpiration(now.minusSeconds(1));
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "valid", previewId))
                .isInstanceOf(AiException.class);
        when(conversations.findByIdAndOwnerIdForUpdate(CONVERSATION, OWNER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "valid", previewId))
                .isInstanceOf(AiException.class);
        verifyNoInteractions(targets, students, classes);
        verify(turns, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"no_read", "another_intent", "wrong_population", "partial", "mixed",
            "unrelated_reference", "missing_approval", "foreign_plan", "old_principal"})
    void onlyTheCompleteCurrentPreviewCanAuthorizeTheWrite(String fault) {
        var proofScope = fault.equals("old_principal")
                ? new AccessScope(90L, OWNER, "MANAGER", List.of(), List.of(), true) : scope;
        var approval = fault.equals("missing_approval") ? null : new ClassEnrollmentApproval(
                previewId, fault.equals("foreign_plan") ? UUID.randomUUID() : planId, target);
        SemanticQuery read = fault.equals("another_intent") ? new SemanticQuery.ActiveCount(true) : new ClassEnrollmentPreview(null, null);
        var section = new OutputScope(read, fault.equals("wrong_population") ? "other" : POPULATION,
                fault.equals("unrelated_reference") ? List.of(new CanonicalReference(Kind.CLASS, 71L)) : List.of(),
                proofScope, now, !fault.equals("partial"), 2, null, approval, null, null);
        var output = new OutputDocument(2, "output_authorization", 1, "0".repeat(64),
                fault.equals("no_read") ? CompletionKind.NO_READ : CompletionKind.READ,
                "preview", "a".repeat(64), fault.equals("no_read") ? List.of() : List.of(section),
                fault.equals("mixed") ? List.of(new OutputNotice(null, List.of(), scope)) : List.of());
        when(evidence.loadOutput(latest)).thenReturn(Optional.of(output));

        assertThatThrownBy(() -> service.confirm(CONVERSATION, "key", previewId)).isInstanceOf(AiException.class);
        verifyNoInteractions(targets, students, classes);
        verify(turns, never()).saveAndFlush(any());
    }

    private static ClassEnrollmentEvidence ready(EnrollmentTarget target) {
        return new ClassEnrollmentEvidence(ClassEnrollmentOutcome.READY, "S5", "A반", target);
    }

}
