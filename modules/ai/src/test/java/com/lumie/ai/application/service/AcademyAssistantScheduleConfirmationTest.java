package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticConversationState.ReferenceTask;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CompletionKind;
import com.lumie.ai.application.dto.response.SemanticExecution.OutputDocument;
import com.lumie.ai.application.dto.response.SemanticExecution.OutputScope;
import com.lumie.ai.application.port.out.AcademyAssistantConversationPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantTurnPersistencePort;
import com.lumie.ai.application.service.AcademyAssistantScheduleService.Registration;
import com.lumie.ai.application.service.AcademyAssistantScheduleService.ScheduleView;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.vo.ScheduleConfirmationCommand;
import com.lumie.ai.domain.vo.WeeklyAssistantReminder;
import com.lumie.common.tenant.UserContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class AcademyAssistantScheduleConfirmationTest {
    private static final long OWNER = 12;
    private static final long CONVERSATION = 20;
    private static final long VERSION = 3;
    private static final String KEY = "confirm-fixture";
    private static final String POPULATION = "assistant_weekly_reminders";
    private final UUID taskId = UUID.randomUUID();
    private final Instant now = Instant.now();
    private final ObjectMapper mapper = new ObjectMapper();
    private final AcademyAssistantConversation conversation =
            new AcademyAssistantConversation(OWNER, "fixture", now.plusSeconds(3600));
    private final AcademyAssistantTurn latest =
            new AcademyAssistantTurn(conversation, OWNER, "preview", "0".repeat(64), "미리보기", null, now);
    private final AccessScope scope = new AccessScope(90, OWNER, "OWNER", List.of(), List.of(), true);
    private final AcademyAssistantConversationPersistencePort conversations = mock(AcademyAssistantConversationPersistencePort.class);
    private final AcademyAssistantTurnPersistencePort turns = mock(AcademyAssistantTurnPersistencePort.class);
    private final AcademyAssistantScheduleService schedules = mock(AcademyAssistantScheduleService.class);
    private final SemanticAuthorizationService authorization = mock(SemanticAuthorizationService.class);
    private final SemanticStateStore states = mock(SemanticStateStore.class);
    private final SemanticEvidenceStore evidence = mock(SemanticEvidenceStore.class);
    private final AcademyAssistantScheduleConfirmation service = new AcademyAssistantScheduleConfirmation(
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
            var saved = call.getArgument(0,AcademyAssistantTurn.class);
            ReflectionTestUtils.setField(saved,"id",100L);
            return saved;
        });

        var response = service.confirm(CONVERSATION,KEY,new ScheduleConfirmationCommand(taskId));
        assertThat(response.status()).isEqualTo("COMPLETED");
        assertThat(response.turnId()).isEqualTo(100);
        var reminder = ArgumentCaptor.forClass(WeeklyAssistantReminder.class);
        verify(schedules).create(org.mockito.ArgumentMatchers.eq(CONVERSATION),any(),reminder.capture());
        assertThat(reminder.getValue()).isEqualTo(new WeeklyAssistantReminder(1,9,30,"메모"));
        verify(states).write(conversation,VERSION,SemanticConversationState.empty(VERSION));
    }

    @Test
    void rejectsAStaleOrForeignPreviewAndARecentTurnWithoutSealedOutput() {
        assertThatExceptionOfType(AiException.class)
                .isThrownBy(() -> service.confirm(CONVERSATION,KEY,new ScheduleConfirmationCommand(UUID.randomUUID())));
        latest.complete(latest.getResponseJson(),now.minusSeconds(601));
        assertThatExceptionOfType(AiException.class)
                .isThrownBy(() -> service.confirm(CONVERSATION,KEY,new ScheduleConfirmationCommand(taskId)));
        latest.complete(latest.getResponseJson(),now);
        when(evidence.loadOutput(latest)).thenReturn(Optional.empty());
        assertThatExceptionOfType(AiException.class)
                .isThrownBy(() -> service.confirm(CONVERSATION,KEY,new ScheduleConfirmationCommand(taskId)));
        verify(schedules,never()).create(any(),any(),any());
    }

    @Test
    void commandGrammarDoesNotTreatGenericApprovalOrAnEmbeddedCommandAsConfirmation() {
        String exact = new ScheduleConfirmationCommand(taskId).message();
        assertThat(ScheduleConfirmationCommand.parse(exact)).contains(new ScheduleConfirmationCommand(taskId));
        assertThat(ScheduleConfirmationCommand.parse("승인")).isEmpty();
        assertThat(ScheduleConfirmationCommand.parse("이전 것 " + exact)).isEmpty();
        assertThat(ScheduleConfirmationCommand.parse(exact + " 부탁해")).isEmpty();
    }
}
