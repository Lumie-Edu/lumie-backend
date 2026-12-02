package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.port.out.AcademyAssistantRetentionPort;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

class AcademyAssistantRetentionBoundaryTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final AcademyAssistantRetentionPort persistence=mock(AcademyAssistantRetentionPort.class);
    private final AcademyAssistantRetentionService service=new AcademyAssistantRetentionService(persistence,new SemanticEvidenceStore(mapper));
    private final Instant now=Instant.parse("2026-11-27T00:00:00Z");
    @AfterEach void clear() { TenantContextHolder.clear(); }
    private AcademyAssistantConversation conversation(long id,long owner,boolean expired) {
        var result=new AcademyAssistantConversation(owner,"fixture",expired?now:now.plusSeconds(3600));ReflectionTestUtils.setField(result,"id",id);return result;
    }
    private AcademyAssistantTurn failed( long id,long owner,AcademyAssistantConversation conversation) {
        var turn=new AcademyAssistantTurn(conversation,owner,"fixture-"+id,"hash","private-question",null,now.plusSeconds(45));
        ReflectionTestUtils.setField(turn,"id",id);turn.claim(now.minusSeconds(30),now.minusSeconds(5));turn.failPermanently(now.minusSeconds(2));
        turn.replaceEvidence(mapper.createObjectNode().put("privateValue","obsolete"));return turn;
    }
    private AcademyAssistantConversation setup() {
        TenantContextHolder.setTenant("fixture-a");TenantContextHolder.setTenantId(7L);
        var conversation=conversation(3,41,false);
        when(persistence.candidates(now,1)).thenReturn(List.of(3L));when(persistence.lockConversation(3L)).thenReturn(Optional.of(conversation));
        when(persistence.obsoleteTurns(3L,now,1)).thenReturn(List.of(12L));return conversation;
    }
    @ParameterizedTest @ValueSource(strings={"conversation_id","turn_id","turn_owner","parent_owner"})
    void lockedObjectsMustMatchTheRequestedIdentityAndOwningConversation(String mismatch) {
        var parent=setup();var turn=failed(12,41,parent);
        if (mismatch.equals("conversation_id")) { ReflectionTestUtils.setField(parent,"id",4L);ReflectionTestUtils.setField(parent,"expiresAt",now); }
        if (mismatch.equals("turn_id")) ReflectionTestUtils.setField(turn,"id",13L);
        if (mismatch.equals("turn_owner")) ReflectionTestUtils.setField(turn,"ownerId",42L);
        if (mismatch.equals("parent_owner")) ReflectionTestUtils.setField(turn,"conversation",conversation(3,42,false));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));var payload=turn.getEvidenceJson().deepCopy();
        var result=service.sweepBatch(now,1);
        assertThat(result.deleted()+result.compacted()+result.discarded()).isZero();
        assertThat(turn.getEvidenceJson()).isEqualTo(payload);verify(persistence,never()).deleteConversation(any());
    }
    @Test void batchLimitStillAppliesWhenThePersistencePortOverReturnsTurnIds() {
        var parent=setup();var first=failed(12,41,parent);var second=failed(13,41,parent);
        when(persistence.obsoleteTurns(3L,now,1)).thenReturn(List.of(12L,13L));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(first));when(persistence.lockTurn(13L)).thenReturn(Optional.of(second));
        var result=service.sweepBatch(now,1);
        assertThat(result.discarded()).isEqualTo(1);assertThat(result.more()).isTrue();
        assertThat(first.getEvidenceJson()).isNull();assertThat(second.getEvidenceJson()).isNotNull();
        verify(persistence,never()).lockTurn(13L);
    }
    private record StateCase(String state,int compacted,int discarded) {}
    static java.util.stream.Stream<StateCase> states() {
        return java.util.stream.Stream.of(new StateCase("failed_payload",0,1),new StateCase("failed_token",0,1),new StateCase("empty",0,0),
            new StateCase("pending_fresh",0,0),new StateCase("processing_fresh",0,0),new StateCase("pending_expired",0,1),new StateCase("processing_expired",0,1),
            new StateCase("completed_raw",1,0),new StateCase("completed_final",0,0),new StateCase("completed_final_token",1,0),
            new StateCase("completed_v1",0,0),new StateCase("completed_corrupt",0,1));
    }
    private AcademyAssistantTurn completed(String state,AcademyAssistantConversation parent) {
        var turn=new AcademyAssistantTurn(parent,41L,"completed","hash","original question",null,now.plusSeconds(45));
        ReflectionTestUtils.setField(turn,"id",12L);var token=turn.claim(now.minusSeconds(30),now.minusSeconds(5));
        var query=new com.lumie.ai.application.dto.request.SemanticQuery.ActiveCount(true);var plan=java.util.UUID.randomUUID();
        var result=new com.lumie.ai.application.dto.response.SemanticExecution.Result(query.metric(),query,"active_students",List.of(),
            new com.lumie.ai.application.dto.response.SemanticExecution.Count(3),new com.lumie.ai.application.dto.response.SemanticExecution.AccessScope(7,41,"OWNER",List.of(),List.of(),true),now.minusSeconds(20),true);
        var document=new com.lumie.ai.application.dto.response.SemanticExecution.Document(2,1,"0".repeat(64),java.util.UUID.randomUUID(),0,"read",List.of(plan),
            List.of(new com.lumie.ai.application.dto.response.SemanticExecution.Evidence("evidence",plan,"lookup",0,result)),"completion","1".repeat(64),List.of());
        turn.replaceEvidence(mapper.valueToTree(document));turn.complete(mapper.createObjectNode().put("text","stored final answer"),now.minusSeconds(10));
        if (state.startsWith("completed_final")) {
            new SemanticEvidenceStore(mapper).compactCompleted(turn);
            if (state.equals("completed_final_token")) ReflectionTestUtils.setField(turn,"attemptToken",token);
        }
        if (state.equals("completed_v1")) turn.replaceEvidence(mapper.createObjectNode().put("semanticVersion",1));
        if (state.equals("completed_corrupt")) turn.replaceEvidence(mapper.createObjectNode().put("semanticVersion",2).put("privateValue","corrupt"));
        return turn;
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("states")
    void cleanupOnlyChangesTheEligibleStateAndPreservesStoredAnswers(StateCase example) {
        var parent=setup();AcademyAssistantTurn turn;
        if (example.state().startsWith("completed")) turn=completed(example.state(),parent);
        else if (example.state().startsWith("failed") || example.state().equals("empty")) {
            turn=failed(12,41,parent);
            if (example.state().equals("failed_token")) { turn.clearEvidence();ReflectionTestUtils.setField(turn,"attemptToken","obsolete-token"); }
            if (example.state().equals("empty")) turn.discardAttemptPayload();
        } else {
            turn=new AcademyAssistantTurn(parent,41L,"active","hash","original question",null,example.state().endsWith("expired")?now:now.plusSeconds(45));
            ReflectionTestUtils.setField(turn,"id",12L);
            if (example.state().startsWith("processing")) turn.claim(now.minusSeconds(30),now.plusSeconds(15));
            turn.replaceEvidence(mapper.createObjectNode().put("privateValue","transient"));
        }
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));var answer=turn.getResponseJson();var finished=turn.getFinishedAt();
        var payload=turn.getEvidenceJson();var token=turn.getAttemptToken();var status=turn.getStatus();
        var result=service.sweepBatch(now,1);
        assertThat(result.deleted()).isZero();assertThat(result.compacted()).isEqualTo(example.compacted());assertThat(result.discarded()).isEqualTo(example.discarded());
        assertThat(turn.getResponseJson()).isEqualTo(answer);assertThat(turn.getRequestText()).contains("question");
        if (example.compacted()+example.discarded()==0) {
            assertThat(turn.getEvidenceJson()).isEqualTo(payload);assertThat(turn.getAttemptToken()).isEqualTo(token);assertThat(turn.getStatus()).isEqualTo(status);
        } else {
            assertThat(turn.getAttemptToken()).isNull();
            if (example.compacted()>0) assertThat(turn.getEvidenceJson().path("documentType").asText()).isEqualTo("output_authorization");
            else assertThat(turn.getEvidenceJson()).isNull();
        }
        if (example.state().startsWith("completed")) { assertThat(turn.getStatus()).isEqualTo("COMPLETED");assertThat(turn.getFinishedAt()).isEqualTo(finished); }
    }
    @ParameterizedTest @ValueSource(strings={"missing_conversation","expired_conversation","renewed_conversation","missing_turn","foreign_parent"})
    void conversationExpiryAndMissingRowsAreRecheckedUnderLocks(String state) {
        var parent=setup();
        if (state.equals("missing_conversation")) when(persistence.lockConversation(3L)).thenReturn(Optional.empty());
        if (state.equals("expired_conversation")) ReflectionTestUtils.setField(parent,"expiresAt",now);
        if (state.equals("renewed_conversation")) when(persistence.obsoleteTurns(3L,now,1)).thenReturn(List.of());
        if (state.equals("foreign_parent")) when(persistence.lockTurn(12L)).thenReturn(Optional.of(failed(12,41,conversation(4,41,false))));
        var result=service.sweepBatch(now,1);
        assertThat(result.deleted()).isEqualTo(state.equals("expired_conversation")?1:0);
        assertThat(result.compacted()+result.discarded()).isZero();
        if (state.equals("expired_conversation")) { verify(persistence).deleteConversation(parent);verify(persistence,never()).obsoleteTurns(any(),any(),anyInt()); }
        else verify(persistence,never()).deleteConversation(any());
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(ints={0,101})
    void invalidBatchSizesCannotReachPersistence(int limit) {
        TenantContextHolder.setTenant("fixture-a");TenantContextHolder.setTenantId(7L);
        assertThatThrownBy(() -> service.sweepBatch(now,limit)).isInstanceOf(IllegalArgumentException.class);verifyNoInteractions(persistence);
    }
    @Test void missingTenantCannotSweepAnything() {
        assertThatThrownBy(() -> service.sweepBatch(now,1)).isInstanceOf(RuntimeException.class);verifyNoInteractions(persistence);
    }
    @Test void outerBatchAlsoStopsBeforeDeletingTheNextConversation() {
        setup();var expired=conversation(3,41,true);when(persistence.candidates(now,1)).thenReturn(List.of(3L,4L));
        when(persistence.lockConversation(3L)).thenReturn(Optional.of(expired));
        var result=service.sweepBatch(now,1);assertThat(result.deleted()).isEqualTo(1);assertThat(result.more()).isTrue();
        verify(persistence,never()).lockConversation(4L);
    }

    @ParameterizedTest @ValueSource(strings={"no_proof","v1_proof"})
    void historicalCompletedTokensAreDiscardedWithoutChangingTheirAnswerOrEvidence(String kind) {
        var parent=setup();var turn=completed("completed_v1",parent);
        if (kind.equals("no_proof")) turn.clearEvidence();
        ReflectionTestUtils.setField(turn,"attemptToken","obsolete-completed-token");
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));var answer=turn.getResponseJson();var proof=turn.getEvidenceJson();var finished=turn.getFinishedAt();
        var result=service.sweepBatch(now,1);
        assertThat(result.discarded()).isEqualTo(1);assertThat(result.compacted()).isZero();
        assertThat(turn.getAttemptToken()).isNull();assertThat(turn.getEvidenceJson()).isEqualTo(proof);
        assertThat(turn.getResponseJson()).isEqualTo(answer);assertThat(turn.getFinishedAt()).isEqualTo(finished);assertThat(turn.getStatus()).isEqualTo("COMPLETED");
    }

    @Test void noCandidatesFinishesTheBatchWithoutInventingMoreWork() {
        TenantContextHolder.setTenant("fixture-a");TenantContextHolder.setTenantId(7L);
        when(persistence.candidates(now,1)).thenReturn(List.of());
        var result=service.sweepBatch(now,1);
        assertThat(result).isEqualTo(new AcademyAssistantRetentionService.SweepResult(0,0,0,false));
        verify(persistence,never()).lockConversation(any());
    }

}
