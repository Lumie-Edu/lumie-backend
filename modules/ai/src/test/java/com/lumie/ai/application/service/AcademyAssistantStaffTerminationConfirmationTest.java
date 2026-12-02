package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery.StaffTerminationPreview;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticConversationState.ReferenceTask;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CompletionKind;
import com.lumie.ai.application.dto.response.SemanticExecution.OutputDocument;
import com.lumie.ai.application.dto.response.SemanticExecution.OutputScope;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffTerminationApproval;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffTerminationTarget;
import com.lumie.ai.application.port.out.AcademyAssistantConversationPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantTurnPersistencePort;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.vo.StaffTerminationConfirmationCommand;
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
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AcademyAssistantStaffTerminationConfirmationTest {
    private static final long CONVERSATION = 20L;
    private static final long OWNER = 12L;
    private static final long STAFF = 60L;
    private static final long ACCOUNT = 30L;
    private static final long VERSION = 5L;
    private static final String POPULATION = "staff_termination_preview";
    private final UUID previewId = UUID.randomUUID();
    private final Instant now = Instant.now();
    private final ObjectMapper mapper = new ObjectMapper();
    private final AccessScope scope = new AccessScope(90, OWNER, "OWNER", List.of(), List.of(), true);
    private final AcademyAssistantConversation conversation =
            new AcademyAssistantConversation(OWNER, "fixture", now.plusSeconds(3600));
    private final AcademyAssistantTurn latest =
            new AcademyAssistantTurn(conversation, OWNER, "preview", "0".repeat(64), "미리보기", null, now);
    private final AcademyAssistantConversationPersistencePort conversations = mock(AcademyAssistantConversationPersistencePort.class);
    private final AcademyAssistantTurnPersistencePort turns = mock(AcademyAssistantTurnPersistencePort.class);
    private final SemanticAuthorizationService authorization = mock(SemanticAuthorizationService.class);
    private final SemanticStateStore states = mock(SemanticStateStore.class);
    private final SemanticEvidenceStore evidence = mock(SemanticEvidenceStore.class);
    private final AuthService accounts = mock(AuthService.class);
    private final StaffTerminationService staff = mock(StaffTerminationService.class);
    private final AcademyAssistantStaffTerminationConfirmation service = new AcademyAssistantStaffTerminationConfirmation(
            conversations, turns, authorization, states, evidence, accounts, staff, mapper);
    private final StaffTerminationConfirmationCommand command = new StaffTerminationConfirmationCommand(previewId);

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
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), POPULATION, scope.stamp());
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
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "request", new StaffTerminationConfirmationCommand(UUID.randomUUID())))
                .isInstanceOf(AiException.class);
        latest.complete(latest.getResponseJson(), now.minusSeconds(601));
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "request", command)).isInstanceOf(AiException.class);
        verifyNoInteractions(accounts, staff);
    }

    @Test
    void rejectsANameThatBecameAmbiguousOrWasReassigned() {
        when(accounts.findAccountIdsByDisplayName("T2", 2)).thenReturn(List.of(ACCOUNT, ACCOUNT + 1), List.of(ACCOUNT + 1));
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "first", command)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "second", command)).isInstanceOf(AiException.class);
        verifyNoInteractions(staff);
    }

    @Test
    void verifiesTheExactStaffVersionAndLeavesNoReceiptOnStaleStaff() {
        when(accounts.findAccountIdsByDisplayName("T2", 2)).thenReturn(List.of(ACCOUNT));
        when(staff.terminateConfirmed(STAFF, ACCOUNT, VERSION)).thenReturn(false);
        assertThatThrownBy(() -> service.confirm(CONVERSATION, "request", command)).isInstanceOf(AiException.class);
        verify(staff).terminateConfirmed(STAFF, ACCOUNT, VERSION);
        verify(turns, never()).saveAndFlush(any());
    }

    @Test
    void recognizesOnlyTheStandaloneApprovalCommand() {
        assertThat(StaffTerminationConfirmationCommand.parse(command.message())).contains(command);
        assertThat(StaffTerminationConfirmationCommand.parse("승인합니다.")).isEmpty();
        assertThat(StaffTerminationConfirmationCommand.parse(command.message() + " 진행해 줘.")).isEmpty();
    }
}
