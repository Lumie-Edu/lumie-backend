package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Selection;
import com.lumie.common.exception.BusinessException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class SemanticDurableSelectionTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticStateStore states=new SemanticStateStore(mapper);
    private final SemanticTurnPersistencePort persistence=mock(SemanticTurnPersistencePort.class);
    private final SemanticAuthorizationService policy=mock(SemanticAuthorizationService.class);
    private final SemanticDomainReader reader=mock(SemanticDomainReader.class);
    private final SemanticExecutionService service=new SemanticExecutionService(persistence,states,new SemanticEvidenceStore(mapper),policy,List.of(reader),mapper);
    private final SemanticQuery query=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("김민준",false,null),null,0);
    private final PendingSlot slot=new PendingSlot(0,Slot.STUDENT,0);
    private final Resource resource=new Resource(Kind.STUDENT,112,"김민준",List.of("B반"));
    private final AccessScope scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private AcademyAssistantConversation conversation;
    private AcademyAssistantTurn turn;
    private String token;

    @BeforeEach void initialize() {
        conversation=new AcademyAssistantConversation(41L,"fixture",Instant.now().plusSeconds(3600));
        ReflectionTestUtils.setField(conversation,"id",3L);
        var pending=SemanticContextTransitions.begin(states.load(conversation).state(),List.of(query));
        pending=SemanticContextTransitions.waitForSelection(pending,3,slot,List.of(new Choice("choice-b",resource)),Instant.now().plusSeconds(120));
        states.write(conversation,0,pending);
        turn=new AcademyAssistantTurn(conversation,41L,"request-key","original-fingerprint","B반 학생 말하는 거야.",null,Instant.now().plusSeconds(45));
        ReflectionTestUtils.setField(turn,"id",12L);
        token=turn.claim(Instant.now(),Instant.now().plusSeconds(15));
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(policy.current(41L)).thenReturn(scope);
        when(reader.supports(query)).thenReturn(true);
        when(reader.authorizeTarget(eq(query),any(),eq(scope))).thenReturn(true);
        when(reader.projectModelTarget(eq(query),any(),eq(scope))).thenReturn(Optional.of(new TargetHint(0,Slot.STUDENT,0,"김민준",List.of("B반"))));
    }

    private ModelContext select(long version,String handle) {
        return service.selectCandidate(12L,new Selection(turn.getGeneration(),token,version,handle));
    }

    @Test void naturalSelectionIsDurableAndAnIdenticalLostResponseCanBeReplayed() throws Exception {
        long version=conversation.getContextVersion();
        var first=select(version,"choice-b");
        var replay=select(version,"choice-b");
        assertThat(first.selectionApplied()).isTrue();
        assertThat(replay).isEqualTo(first);
        assertThat(states.load(conversation).state().selectedRefs()).containsExactly(new Binding(slot,resource));
        assertThat(conversation.getContextVersion()).isEqualTo(version+1);
        assertThat(turn.getSelectionHandle()).isNull();
        assertThat(turn.getRequestFingerprint()).isEqualTo("original-fingerprint");
        assertThat(mapper.writeValueAsString(first)).doesNotContain("112","choice-b","receipt","candidateSet");
        verify(reader,never()).read(any(),any());
    }
    @Test void failedAutomaticAndExplicitRetriesKeepTheVerifiedSelection() throws Exception {
        long source=conversation.getContextVersion();select(source,"choice-b");
        var receipt=turn.getSelectionReceiptJson();
        turn.scheduleRetry(Instant.now().plusSeconds(30));
        token=turn.claim(Instant.now(),Instant.now().plusSeconds(15));
        assertThat(select(source,"choice-b").selectionApplied()).isTrue();
        turn.failPermanently(Instant.now());
        turn.explicitRetry("explicit-retry",Instant.now().plusSeconds(45));
        token=turn.claim(Instant.now(),Instant.now().plusSeconds(15));
        assertThat(select(source,"choice-b").selectionApplied()).isTrue();
        assertThat(turn.getSelectionReceiptJson()).isEqualTo(receipt);
        turn.complete(mapper.createObjectNode(),Instant.now());
        assertThat(turn.getSelectionReceiptJson()).isNull();
    }

    @Test void replayReauthorizesAndRejectsDifferentHandleOrReplacementTask() {
        long source=conversation.getContextVersion();select(source,"choice-b");
        assertThatThrownBy(() -> select(source,"choice-other")).isInstanceOf(BusinessException.class);
        when(reader.authorizeTarget(eq(query),any(),eq(scope))).thenReturn(false);
        assertThatThrownBy(() -> select(source,"choice-b")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.authorizeClaim(12L)).isInstanceOf(BusinessException.class);
        when(reader.authorizeTarget(eq(query),any(),eq(scope))).thenReturn(true);
        var current=states.load(conversation).state();
        states.write(conversation,current.contextVersion(),SemanticContextTransitions.begin(current,List.of(query)));
        assertThatThrownBy(() -> select(source,"choice-b")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.modelContext(12L,turn.getGeneration(),token)).isInstanceOf(BusinessException.class);
    }

    @ParameterizedTest @ValueSource(strings={"token","generation","version","handle","expiry","owner","authorization"})
    void invalidSelectionCannotMutateTheTaskOrCheckpoint(String invalid) {
        long version=conversation.getContextVersion();
        String handle="choice-b";int generation=turn.getGeneration();String attempt=token;
        switch(invalid) {
            case "token" -> attempt="stale-token";
            case "generation" -> generation++;
            case "version" -> version++;
            case "handle" -> handle="112";
            case "expiry" -> ((com.fasterxml.jackson.databind.node.ObjectNode)conversation.getContextJson().path("semanticV2").path("candidateSet")).put("expiresAt",Instant.EPOCH.toString());
            case "owner" -> ReflectionTestUtils.setField(turn,"ownerId",42L);
            case "authorization" -> when(reader.authorizeTarget(eq(query),any(),eq(scope))).thenReturn(false);
            default -> throw new IllegalArgumentException(invalid);
        }
        var before=conversation.getContextJson().deepCopy();
        var request=new Selection(generation,attempt,version,handle);
        assertThatThrownBy(() -> service.selectCandidate(12L,request)).isInstanceOf(BusinessException.class);
        assertThat(conversation.getContextJson()).isEqualTo(before);
        assertThat(turn.getSelectionReceiptJson()).isNull();
    }

    @Test void changedSelectedIdentityCannotReplayEvenInsideTheSameTask() {
        long source=conversation.getContextVersion();select(source,"choice-b");
        var selected=(com.fasterxml.jackson.databind.node.ObjectNode)conversation.getContextJson().path("semanticV2").path("selectedRefs").get(0).path("resource");
        selected.put("id",113);
        assertThatThrownBy(() -> select(source,"choice-b")).isInstanceOf(BusinessException.class);
    }

    @Test void malformedCheckpointFailsClosedWithoutGenericServerFailure() {
        long source=conversation.getContextVersion();select(source,"choice-b");
        ReflectionTestUtils.setField(turn,"selectionReceiptJson",mapper.nullNode());
        assertThatThrownBy(() -> select(source,"choice-b")).isInstanceOf(BusinessException.class);
    }

    @Test void aRoleChangeReauthorizesTheSelectedBindingAtReplayAndClaim() {
        long source=conversation.getContextVersion();select(source,"choice-b");
        var changed=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(112L),true);
        when(policy.current(41L)).thenReturn(changed);
        when(reader.authorizeTarget(eq(query),any(),eq(changed))).thenReturn(false);
        assertThatThrownBy(() -> select(source,"choice-b")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.authorizeClaim(12L)).isInstanceOf(BusinessException.class);
        verify(reader,atLeastOnce()).authorizeTarget(eq(query),any(),eq(changed));
    }

    @Test void explicitPublicSelectionUsesTheSameCheckpointForClaimAndContinuation() {
        var receipt=service.selectCandidate(conversation,41L,"choice-b");
        ReflectionTestUtils.setField(turn,"selectionHandle","choice-b");
        turn.recordSelectionReceipt(mapper.valueToTree(receipt));
        assertThat(service.modelContext(12L,turn.getGeneration(),token).selectionApplied()).isTrue();
        service.authorizeClaim(12L);
        assertThat(select(receipt.sourceContextVersion(),"choice-b").selectionApplied()).isTrue();
    }

}
