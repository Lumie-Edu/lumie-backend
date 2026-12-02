package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class SemanticChoiceSlotProjectionTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticStateStore states=new SemanticStateStore();
    private final SemanticTurnPersistencePort persistence=mock(SemanticTurnPersistencePort.class);
    private final SemanticDomainReader reader=mock(SemanticDomainReader.class);
    private final SemanticAuthorizationService authorization=mock(SemanticAuthorizationService.class);
    private final SemanticExecutionService service=new SemanticExecutionService(persistence,states,new SemanticEvidenceStore(),authorization,SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());
    private final AccessScope scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private ChatbotConversation conversation;
    private String token;

    @BeforeEach void initialize() {
        conversation=new ChatbotConversation(41L,"choice-slot",Instant.now().plusSeconds(3600));
        ReflectionTestUtils.setField(conversation,"id",3L);
        var turn=new ChatbotTurn(conversation,41L,"choice-turn","fingerprint","question",null,Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(turn,"id",12L);
        token=turn.claim(Instant.now(),Instant.now().plusSeconds(60));
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation));
        when(authorization.current(41L)).thenReturn(scope);
        when(reader.supports(any())).thenReturn(true);
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(true);
    }

    private void offer(PendingSlot slot,Instant expiry) {
        var original=states.load(conversation).state();
        var target=new SemanticQuery.Target("ambiguous",false);
        var query=new SemanticQuery.ExamStatistics(target,List.of(target,target),null);
        var pending=SemanticContextTransitions.waitForTarget(SemanticContextTransitions.begin(original,List.of(query),Scope.CURRENT),new PendingSlot(0,Slot.EXAM,0));
        var waiting=SemanticContextTransitions.waitForSelection(pending,3,slot,
                List.of(new Choice("opaque",new Resource(Kind.CLASS,302,"Class label",List.of()))),expiry);
        states.write(conversation,original.contextVersion(),waiting);
    }

    @Test void offeredSlotUsesCandidateBindingAmongMultiplePendingTargetsAndGroupOrdinal() {
        var expected=new PendingSlot(0,Slot.CLASS_SCOPE,1);
        offer(expected,Instant.now().plusSeconds(120));
        var context=service.modelContext(12L,1,token);
        assertThat(context.pendingSlots()).hasSizeGreaterThan(1);
        assertThat(context.pendingSlots().getFirst()).isNotEqualTo(expected);
        assertThat(context.choices()).hasSize(1);
        assertThat(mapper.valueToTree(context).path("choiceSlot")).isEqualTo(mapper.valueToTree(expected));
        assertThat(context.contextVersion()).isEqualTo(conversation.getContextVersion());
        verify(reader,never()).read(any(),any());
    }

    @Test void expiredCandidateCannotExposeAnyChoiceBinding() {
        offer(new PendingSlot(0,Slot.CLASS_SCOPE,1),Instant.now().minusSeconds(1));
        var context=service.modelContext(12L,1,token);
        assertThat(context.reconfirm()).isTrue();assertThat(context.choices()).isEmpty();
        assertThat(mapper.valueToTree(context).path("choiceSlot").isNull()).isTrue();
        verify(reader,never()).authorizeTarget(any(),any(),any());
    }

    @Test void freshlyDeniedCandidateCannotExposeAnyChoiceBinding() {
        offer(new PendingSlot(0,Slot.CLASS_SCOPE,1),Instant.now().plusSeconds(120));
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(false);
        var context=service.modelContext(12L,1,token);
        assertThat(context.reconfirm()).isTrue();assertThat(context.choices()).isEmpty();
        assertThat(mapper.valueToTree(context).path("choiceSlot").isNull()).isTrue();
        verify(reader,never()).read(any(),any());
    }
}
