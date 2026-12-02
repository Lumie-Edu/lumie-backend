package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.StaffTerminationPreview;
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
import com.lumie.ai.application.dto.response.SemanticExecution.StaffTerminationApproval;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffTerminationTarget;
import com.lumie.ai.application.port.out.ChatbotConversationPersistencePort;
import com.lumie.ai.application.port.out.ChatbotTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.common.auth.Role;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.staff.api.StaffTerminationService;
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

class ChatbotStaffTerminationConfirmationTest {
    private static final long CONVERSATION = 20L;
    private static final long OWNER = 12L;
    private static final long STAFF = 60L;
    private static final long ACCOUNT = 30L;
    private static final long VERSION = 5L;
    private static final String POPULATION = "staff_termination_preview";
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
    private final AuthService accounts = mock(AuthService.class);
    private final StaffTerminationService staff = mock(StaffTerminationService.class);
    private final ChatbotStaffTerminationConfirmation service = new ChatbotStaffTerminationConfirmation(
            conversations, turns, authorization, states, evidence, accounts, staff, mapper);

    @BeforeEach
    void setup() {
        UserContextHolder.setUserId(OWNER);
        UserContextHolder.setUserRole(Role.OWNER);
        ReflectionTestUtils.setField(conversation, "id", CONVERSATION);
        when(authorization.currentPrincipal(OWNER)).thenReturn(scope);
        when(conversations.findByIdAndOwnerIdForUpdate(CONVERSATION, OWNER)).thenReturn(Optional.of(conversation));
        when(turns.findLatestInteractive(CONVERSATION, OWNER)).thenReturn(Optional.of(latest));
        latest.complete(mapper.createObjectNode().put("templateCode", "facts"), now);
        var query = new StaffTerminationPreview("T2");
        var plan = new ResolvedPlan(planId, 0, query, List.of(), POPULATION, scope.stamp());
        var completed = new SemanticConversationState(2, VERSION, Phase.COMPLETED, UUID.randomUUID(),
                List.of(query), List.of(), List.of(), null, null, List.of(plan), List.of(plan),
                ReferenceTask.empty(), Scope.CURRENT);
        when(states.load(conversation)).thenReturn(new SemanticStateStore.Loaded(completed, SemanticStateStore.LoadStatus.READY));
        var approval = new StaffTerminationApproval(previewId, plan.id(), new StaffTerminationTarget(STAFF, ACCOUNT, VERSION));
        var outputScope = new OutputScope(new StaffTerminationPreview(null), POPULATION, List.of(), scope, now, true, 2, approval);
        when(evidence.loadOutput(latest)).thenReturn(Optional.of(new OutputDocument(2, "output_authorization", 1,
                "0".repeat(64), CompletionKind.READ, "fixture", "0".repeat(64), List.of(outputScope), List.of())));
    }

    @AfterEach
    void clearActor() {
        UserContextHolder.clear();
    }

    @Test
    void expiredOrDifferentPreviewNeverReachesStaff() {
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "request", UUID.randomUUID()))
                .isInstanceOf(AiException.class);
        latest.complete(latest.getResponseJson(), now.minusSeconds(601));
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "request", previewId)).isInstanceOf(AiException.class);
        verifyNoInteractions(accounts, staff);
    }

    @Test
    void rejectsANameThatBecameAmbiguousOrWasReassigned() {
        when(accounts.findAccountIdsByDisplayName("T2", 2)).thenReturn(List.of(ACCOUNT, ACCOUNT + 1), List.of(ACCOUNT + 1));
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "first", previewId)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "second", previewId)).isInstanceOf(AiException.class);
        verifyNoInteractions(staff);
    }

    @Test
    void verifiesTheExactStaffVersionAndLeavesNoReceiptOnStaleStaff() {
        when(accounts.findAccountIdsByDisplayName("T2", 2)).thenReturn(List.of(ACCOUNT));
        when(staff.terminateConfirmed(STAFF, ACCOUNT, VERSION)).thenReturn(false);
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "request", previewId)).isInstanceOf(AiException.class);
        verify(staff).terminateConfirmed(STAFF, ACCOUNT, VERSION);
        verify(turns, never()).saveAndFlush(any());
    }
    @Test
    void approvedChangeReturnsOneReceiptAndCannotBeRepeatedOrReassigned() {
        when(accounts.findAccountIdsByDisplayName("T2", 2)).thenReturn(List.of(ACCOUNT));
        when(staff.terminateConfirmed(STAFF, ACCOUNT, VERSION)).thenReturn(true);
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
        assertThat(approved.response().path("templateCode").asText()).isEqualTo("staff_terminated");
        verify(states).write(conversation, VERSION, SemanticConversationState.empty(VERSION));

        var replay = service.confirm(CONVERSATION, "confirmed", previewId);
        assertThat(replay.duplicate()).isTrue();
        assertThat(replay.response()).isEqualTo(approved.response());
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "confirmed", UUID.randomUUID()))
                .isInstanceOf(AiException.class);
        UserContextHolder.setUserRole(Role.INSTRUCTOR);
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "confirmed", previewId))
                .isInstanceOf(AiException.class);
        verify(staff).terminateConfirmed(STAFF, ACCOUNT, VERSION);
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
        verifyNoInteractions(accounts, staff);
        verify(turns, never()).saveAndFlush(any());
    }


    @ParameterizedTest
    @ValueSource(strings = {"no_read", "another_intent", "wrong_population", "partial", "mixed",
            "unrelated_reference", "missing_approval", "foreign_plan", "old_principal"})
    void onlyTheCompleteCurrentPreviewCanAuthorizeTheWrite(String fault) {
        var proofScope = fault.equals("old_principal")
                ? new AccessScope(90L, OWNER, "MANAGER", List.of(), List.of(), true) : scope;
        var approval = fault.equals("missing_approval") ? null : new StaffTerminationApproval(
                previewId, fault.equals("foreign_plan") ? UUID.randomUUID() : planId, new StaffTerminationTarget(STAFF, ACCOUNT, VERSION));
        SemanticQuery read = fault.equals("another_intent") ? new SemanticQuery.ActiveCount(true) : new StaffTerminationPreview(null);
        var section = new OutputScope(read, fault.equals("wrong_population") ? "other" : POPULATION,
                fault.equals("unrelated_reference") ? List.of(new CanonicalReference(Kind.CLASS, 71L)) : List.of(),
                proofScope, now, !fault.equals("partial"), 2, approval);
        var output = new OutputDocument(2, "output_authorization", 1, "0".repeat(64),
                fault.equals("no_read") ? CompletionKind.NO_READ : CompletionKind.READ,
                "preview", "a".repeat(64), fault.equals("no_read") ? List.of() : List.of(section),
                fault.equals("mixed") ? List.of(new OutputNotice(null, List.of(), scope)) : List.of());
        when(evidence.loadOutput(latest)).thenReturn(Optional.of(output));

        assertThatThrownBy(() -> service.confirm(CONVERSATION, "key", previewId)).isInstanceOf(AiException.class);
        verifyNoInteractions(accounts, staff);
        verify(turns, never()).saveAndFlush(any());
    }

}
