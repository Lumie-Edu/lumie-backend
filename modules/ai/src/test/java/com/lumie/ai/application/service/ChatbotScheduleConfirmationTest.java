package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.ChatbotConfirmationCommand.Action;
import com.lumie.ai.application.dto.request.SemanticQuery;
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
import com.lumie.ai.application.port.out.ChatbotConversationPersistencePort;
import com.lumie.ai.application.port.out.ChatbotTurnPersistencePort;
import com.lumie.ai.application.service.ChatbotScheduleService.Registration;
import com.lumie.ai.application.service.ChatbotScheduleService.ScheduleView;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.vo.WeeklyChatbotReminder;
import com.lumie.common.tenant.UserContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class ChatbotScheduleConfirmationTest {
    private static final long OWNER = 12;
    private static final long CONVERSATION = 20;
    private static final long VERSION = 3;
    private static final String KEY = "confirm-fixture";
    private static final String POPULATION = "assistant_weekly_reminders";
    private final UUID taskId = UUID.randomUUID();
    private final Instant now = Instant.now();
    private final ObjectMapper mapper = new ObjectMapper();
    private final ChatbotConversation conversation =
            new ChatbotConversation(OWNER, "fixture", now.plusSeconds(3600));
    private final ChatbotTurn latest =
            new ChatbotTurn(conversation, OWNER, "preview", "0".repeat(64), "미리보기", null, now);
    private final AccessScope scope = new AccessScope(90, OWNER, "OWNER", List.of(), List.of(), true);
    private final ChatbotConversationPersistencePort conversations = mock(ChatbotConversationPersistencePort.class);
    private final ChatbotTurnPersistencePort turns = mock(ChatbotTurnPersistencePort.class);
    private final ChatbotScheduleService schedules = mock(ChatbotScheduleService.class);
    private final SemanticAuthorizationService authorization = mock(SemanticAuthorizationService.class);
    private final SemanticStateStore states = mock(SemanticStateStore.class);
    private final SemanticEvidenceStore evidence = mock(SemanticEvidenceStore.class);
    private final ChatbotScheduleConfirmation service = new ChatbotScheduleConfirmation(
            conversations, turns, schedules, authorization, states, evidence, mapper);

    @BeforeEach
    void prepareCompletedPreview() {
        UserContextHolder.setUserId(OWNER);
        ReflectionTestUtils.setField(conversation,"id",CONVERSATION);
        ReflectionTestUtils.setField(conversation,"contextVersion",VERSION);
        when(conversations.findByIdAndOwnerIdForUpdate(CONVERSATION,OWNER)).thenReturn(Optional.of(conversation));
        when(authorization.currentPrincipal(OWNER)).thenReturn(scope);
        when(turns.findLatestInteractive(CONVERSATION,OWNER)).thenReturn(Optional.of(latest));
        latest.complete(mapper.createObjectNode().put("templateCode","facts"),now);
        var query = new SemanticQuery.SchedulePreview(1,9,30,"메모");
        var plan = new ResolvedPlan(UUID.randomUUID(),0,query,List.of(),POPULATION,scope.stamp());
        var completed = new SemanticConversationState(2,VERSION,Phase.COMPLETED,taskId,
                List.of(query),List.of(),List.of(),null,null,List.of(plan),List.of(plan),
                ReferenceTask.empty(),Scope.CURRENT);
        when(states.load(conversation)).thenReturn(new SemanticStateStore.Loaded(completed,SemanticStateStore.LoadStatus.READY));
        var output = new OutputDocument(2,"output_authorization",1,"0".repeat(64),
                CompletionKind.READ,"fixture-completion","0".repeat(64),
                List.of(new OutputScope(new SemanticQuery.SchedulePreview(null,null,null,null),POPULATION,
                        List.of(),scope,now,true)),List.of());
        when(evidence.loadOutput(latest)).thenReturn(Optional.of(output));
    }

    @AfterEach
    void clearActor() {
        UserContextHolder.clear();
    }

    @Test
    void exactUserCommandConfirmsOneCurrentPreviewAndCompletesTheTurn() {
        when(schedules.create(any(),any(),any())).thenReturn(new Registration(
                new ScheduleView(50L,CONVERSATION,1,9,30,"메모","Asia/Seoul",
                        now.plusSeconds(800),null,null),false));
        when(turns.saveAndFlush(any())).thenAnswer(call -> {
            var saved = call.getArgument(0,ChatbotTurn.class);
            ReflectionTestUtils.setField(saved,"id",100L);
            return saved;
        });

        var response = service.confirm(CONVERSATION,KEY,taskId);
        assertThat(response.status()).isEqualTo("COMPLETED");
        assertThat(response.turnId()).isEqualTo(100);
        var reminder = ArgumentCaptor.forClass(WeeklyChatbotReminder.class);
        verify(schedules).create(org.mockito.ArgumentMatchers.eq(CONVERSATION),any(),reminder.capture());
        assertThat(reminder.getValue()).isEqualTo(new WeeklyChatbotReminder(1,9,30,"메모"));
        verify(states).write(conversation,VERSION,SemanticConversationState.empty(VERSION));
    }

    @Test
    void rejectsAStaleOrForeignPreviewAndARecentTurnWithoutSealedOutput() {
        assertThatExceptionOfType(AiException.class)
                .isThrownBy(() -> service.confirm(CONVERSATION,KEY,UUID.randomUUID()));
        latest.complete(latest.getResponseJson(),now.minusSeconds(601));
        assertThatExceptionOfType(AiException.class)
                .isThrownBy(() -> service.confirm(CONVERSATION,KEY,taskId));
        latest.complete(latest.getResponseJson(),now);
        when(evidence.loadOutput(latest)).thenReturn(Optional.empty());
        assertThatExceptionOfType(AiException.class)
                .isThrownBy(() -> service.confirm(CONVERSATION,KEY,taskId));
        verify(schedules,never()).create(any(),any(),any());
    }


    @Test
    void duplicateKeyOnlyReplaysTheExactScheduleReceipt() {
        var receipt = new ChatbotTurn(conversation, OWNER, KEY, ChatbotTurnService.fingerprint(
                Action.SCHEDULE.message(taskId) + "\u0000"), "승인", null, now);
        var body = mapper.createObjectNode().put("templateCode", "schedule_registered");
        receipt.completeScheduleOutput(ChatbotTurn.Origin.SCHEDULE_CONFIRMATION, body, now);
        when(turns.findByConversationIdAndIdempotencyKey(CONVERSATION, KEY)).thenReturn(Optional.of(receipt));

        var replay = service.confirm(CONVERSATION, KEY, taskId);
        assertThat(replay.duplicate()).isTrue();
        assertThat(replay.response()).isEqualTo(body);
        assertThatExceptionOfType(AiException.class).isThrownBy(() -> service.confirm(CONVERSATION, KEY, UUID.randomUUID()));

        var ordinaryTurn = new ChatbotTurn(conversation, OWNER, KEY, receipt.getRequestFingerprint(), "이전 대화", null, now);
        ordinaryTurn.complete(mapper.createObjectNode().put("templateCode", "facts"), now);
        when(turns.findByConversationIdAndIdempotencyKey(CONVERSATION, KEY)).thenReturn(Optional.of(ordinaryTurn));
        assertThatExceptionOfType(AiException.class).isThrownBy(() -> service.confirm(CONVERSATION, KEY, taskId));
        verify(schedules, never()).create(any(), any(), any());
    }

    @Test
    void aChangedPrincipalCannotApproveAPreviouslyAuthorizedSchedule() {
        when(authorization.currentPrincipal(OWNER)).thenReturn(
                new AccessScope(90, OWNER, "MANAGER", List.of(), List.of(), true));
        assertThatExceptionOfType(AiException.class).isThrownBy(() -> service.confirm(CONVERSATION, KEY, taskId));
        verify(schedules, never()).create(any(), any(), any());
    }

    @Test
    void invalidKeysAndExpiredConversationNeverRegisterAReminder() {
        for (String key : new String[]{null, " ", "a".repeat(129)}) {
            assertThatExceptionOfType(AiException.class).isThrownBy(() -> service.confirm(CONVERSATION, key, taskId));
        }
        conversation.renewExpiration(now.minusSeconds(1));
        assertThatExceptionOfType(AiException.class).isThrownBy(() -> service.confirm(CONVERSATION, KEY, taskId));
        when(conversations.findByIdAndOwnerIdForUpdate(CONVERSATION, OWNER)).thenReturn(Optional.empty());
        assertThatExceptionOfType(AiException.class).isThrownBy(() -> service.confirm(CONVERSATION, KEY, taskId));
        verify(schedules, never()).create(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"no_read", "other_population", "incomplete", "mixed", "another_actor", "unrelated_reference"})
    void staleOrMixedReadProofCannotRegisterTheSchedule(String fault) {
        var proofActor = fault.equals("another_actor")
                ? new AccessScope(90L, OWNER + 1, "OWNER", List.of(), List.of(), true) : scope;
        var proof = new OutputScope(new SemanticQuery.SchedulePreview(null, null, null, null),
                fault.equals("other_population") ? "another_scope" : POPULATION,
                fault.equals("unrelated_reference") ? List.of(new CanonicalReference(Kind.CLASS, 11L)) : List.of(),
                proofActor, now, !fault.equals("incomplete"));
        var output = new OutputDocument(2, "output_authorization", 1, "0".repeat(64),
                fault.equals("no_read") ? CompletionKind.NO_READ : CompletionKind.READ,
                "preview", "0".repeat(64), fault.equals("no_read") ? List.of() : List.of(proof),
                fault.equals("mixed") ? List.of(new OutputNotice(null, List.of(), scope)) : List.of());
        when(evidence.loadOutput(latest)).thenReturn(Optional.of(output));

        assertThatExceptionOfType(AiException.class).isThrownBy(() -> service.confirm(CONVERSATION, KEY, taskId));
        verify(schedules, never()).create(any(), any(), any());
        verify(turns, never()).saveAndFlush(any());
    }
}
