package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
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
import com.lumie.common.exception.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

class SemanticModelContextTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticStateStore states=new SemanticStateStore();
    private final SemanticTurnPersistencePort persistence=mock(SemanticTurnPersistencePort.class);
    private final SemanticDomainReader reader=mock(SemanticDomainReader.class);
    private final SemanticAuthorizationService policy=mock(SemanticAuthorizationService.class);
    private final SemanticExecutionService service=new SemanticExecutionService(persistence,states,new SemanticEvidenceStore(),policy,SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());
    private final AccessScope scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private final SemanticQuery query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
    private final PendingSlot slot=new PendingSlot(0,Slot.CLASS,0);
    private ChatbotTurn turn;
    private String token;
    @BeforeEach void initialize() {
        var conversation=new ChatbotConversation(41L,"synthetic",Instant.now().plusSeconds(3600));
        ReflectionTestUtils.setField(conversation,"id",3L);
        var state=SemanticContextTransitions.begin(states.load(conversation).state(),List.of(query),Scope.CURRENT);
        var plan=new ResolvedPlan(java.util.UUID.randomUUID(),0,query,List.of(new Binding(slot,new Resource(Kind.CLASS,301,"A반",List.of("강사 가")))),"class_members",scope.stamp());
        states.write(conversation,0,SemanticContextTransitions.resolved(state,List.of(plan)));
        turn=new ChatbotTurn(conversation,41L,"synthetic-turn","fingerprint","후속 질문",null,Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(turn,"id",12L);
        token=turn.claim(Instant.now(),Instant.now().plusSeconds(60));
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation));
        when(policy.current(41L)).thenReturn(scope);
        when(reader.supports(any())).thenReturn(true);
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(true);
        when(reader.projectModelTarget(any(),any(),any())).thenCallRealMethod();
    }
    @Test void modelContextContainsTypedQueriesAndDisplayHintsButNoAuthorityOrFacts() {
        var context=service.modelContext(12L,1,token);
        assertThat(context.activeTask()).containsExactly(query);
        assertThat(context.selectedTargets()).hasSize(1);
        assertThat(context.selectedTargets().getFirst().name()).isEqualTo("A반");
        assertThat(context.contextVersion()).isEqualTo(turn.getConversation().getContextVersion());
        var json=mapper.valueToTree(context);
        for (String field:List.of("id","tenantId","ownerId","actorId","authorization","plans","lastSuccessfulPlan","referenceTask","evidence","values")) {
            assertThat(json.findValue(field)).as("private field %s",field).isNull();
        }
        verify(reader,never()).read(any(),any());
    }
    @Test void revokedCanonicalTargetsYieldAnEmptyReconfirmationContext() {
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(false);
        var context=service.modelContext(12L,1,token);
        assertThat(context.reconfirm()).isTrue();
        assertThat(context.activeTask()).isEmpty();
        assertThat(context.selectedTargets()).isEmpty();
        assertThat(context.choices()).isEmpty();
    }
    @Test void wrongAttemptCannotReadModelContext() {
        assertThatThrownBy(() -> service.modelContext(12L,1,"wrong-token")).isInstanceOf(BusinessException.class);
        verify(reader,never()).authorizeTarget(any(),any(),any());
    }
    @Test void currentOpaqueChoicesAreReauthorizedBeforeProjection() {
        var current=states.load(turn.getConversation()).state();
        var state=SemanticContextTransitions.begin(current,List.of(query),Scope.CURRENT);
        state=SemanticContextTransitions.waitForSelection(state,3,slot,List.of(new Choice("opaque",new Resource(Kind.CLASS,302,"A반",List.of("강사 나")))),Instant.now().plusSeconds(120));
        states.write(turn.getConversation(),current.contextVersion(),state);
        assertThat(service.modelContext(12L,1,token).choices()).containsExactly(new ChoiceView("opaque","A반",List.of("강사 나")));
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(false);
        assertThat(service.modelContext(12L,1,token).choices()).isEmpty();
        assertThat(service.modelContext(12L,1,token).reconfirm()).isTrue();
    }
    @Test void anOldPublicHandleWithoutTaskProvenanceRequiresReconfirmation() {
        ReflectionTestUtils.setField(turn,"selectionHandle","opaque");
        assertThat(service.modelContext(12L,1,token).selectionApplied()).isFalse();
        assertThat(service.modelContext(12L,1,token).reconfirm()).isTrue();
    }
    @Test void allSemanticOperationsLockConversationBeforeTurnLikePublicRetry() {
        service.modelContext(12L,1,token);
        var order=inOrder(persistence);
        order.verify(persistence).findIdentity(12L);
        order.verify(persistence).lockConversation(3L,41L);
        order.verify(persistence).lockTurn(12L);
    }
    private void mutatePersistedState(java.util.function.Consumer<com.fasterxml.jackson.databind.node.ObjectNode> change) {
        var conversation=turn.getConversation();
        var root=((com.fasterxml.jackson.databind.node.ObjectNode)conversation.getContextJson()).deepCopy();
        var state=(com.fasterxml.jackson.databind.node.ObjectNode)root.path("semanticV2");
        state.put("contextVersion",conversation.getContextVersion()+1);change.accept(state);conversation.updateContext(root);
    }
    private void assertEmptyReconfirmation() {
        var result=service.modelContext(12L,1,token);
        assertThat(result.reconfirm()).isTrue();assertThat(result.activeTask()).isEmpty();
        assertThat(result.selectedTargets()).isEmpty();assertThat(result.choices()).isEmpty();
        assertThat(service.claimProjection(12L,1,token).taskReadDisposition()).isEqualTo(TaskReadDisposition.RECONFIRM);
        verify(reader,never()).read(any(),any());
    }
    @ParameterizedTest @ValueSource(ints={-1,1})
    void selectedReferencesWithInvalidTaskIndexesNeverReachTheModel(int index) {
        mutatePersistedState(state -> ((com.fasterxml.jackson.databind.node.ObjectNode)state.path("selectedRefs").get(0).path("slot")).put("taskIndex",index));
        assertEmptyReconfirmation();
    }
    @ParameterizedTest @ValueSource(strings={"conversation","version","expired","negative_slot","outside_slot","missing_expiry","missing_id"})
    void unverifiedCandidateBindingsNeverReachTheModel(String mismatch) {
        var current=states.load(turn.getConversation()).state();
        var waiting=SemanticContextTransitions.waitForSelection(SemanticContextTransitions.begin(current,List.of(query),Scope.CURRENT),3,slot,
                List.of(new Choice("opaque",new Resource(Kind.CLASS,302,"fixture",List.of()))),Instant.now().plusSeconds(120));
        states.write(turn.getConversation(),current.contextVersion(),waiting);
        mutatePersistedState(state -> {
            var candidate=(com.fasterxml.jackson.databind.node.ObjectNode)state.path("candidateSet");
            candidate.put("contextVersion",state.path("contextVersion").asLong());
            switch(mismatch) {
                case "conversation" -> candidate.put("conversationId",4);
                case "version" -> candidate.put("contextVersion",-1);
                case "expired" -> candidate.put("expiresAt",Instant.now().minusSeconds(1).toString());
                case "negative_slot" -> ((com.fasterxml.jackson.databind.node.ObjectNode)candidate.path("slot")).put("taskIndex",-1);
                case "outside_slot" -> ((com.fasterxml.jackson.databind.node.ObjectNode)candidate.path("slot")).put("taskIndex",1);
                case "missing_expiry" -> candidate.putNull("expiresAt");
                case "missing_id" -> candidate.putNull("id");
                default -> throw new IllegalArgumentException("Unknown test case");
            }
        });
        assertEmptyReconfirmation();
    }
    @Test void domainAuthorizationFailureReconfirmsWithoutPrivateProjection() {
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenThrow(new com.lumie.ai.domain.exception.AiException(com.lumie.ai.domain.exception.AiErrorCode.SEMANTIC_ACCESS_DENIED));
        assertEmptyReconfirmation();
    }
    @Test void legacyOrUnverifiedStateDoesNotSupplyAnyModelAuthority() {
        turn.getConversation().updateContext(mapper.createObjectNode().put("legacyPrivate","fixture"));
        assertEmptyReconfirmation();
    }
    private String projectedDisposition() {
        return service.claimProjection(12L,1,token).taskReadDisposition().name();
    }
    @Test void revokedBoundTargetIsRestrictedWithoutDuplicatingAuthorization() throws Exception {
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(false);
        assertThat(projectedDisposition()).isEqualTo("RESTRICTED");
        verify(reader,times(1)).authorizeTarget(any(),any(),eq(scope));
        verify(reader,never()).read(any(),any());
    }
    @Test void aRedactedButAuthorizedProjectionRemainsAvailable() throws Exception {
        doReturn(Optional.of(new TargetHint(0,Slot.CLASS,0,"허용 대상",List.of()))).when(reader).projectModelTarget(any(),any(),eq(scope));
        assertThat(projectedDisposition()).isEqualTo("AVAILABLE");
        verify(reader,never()).authorizeTarget(any(),any(),any());
    }
    @Test void unverifiedStoredContextIsReconfirmationRatherThanPermissionDenial() throws Exception {
        turn.getConversation().updateContext(mapper.createObjectNode().put("legacy","unverified"));
        assertThat(projectedDisposition()).isEqualTo("RECONFIRM");
        verify(reader,never()).projectModelTarget(any(),any(),any());
    }
    @Test void anUnprovenPublicHandleDoesNotBecomeAPermissionDenial() throws Exception {
        ReflectionTestUtils.setField(turn,"selectionHandle","unproven");
        assertThat(projectedDisposition()).isEqualTo("RECONFIRM");
    }
    @Test void genericDomainFailureDoesNotFabricateAPermissionDenial() throws Exception {
        doThrow(new com.lumie.ai.domain.exception.AiException(com.lumie.ai.domain.exception.AiErrorCode.INVALID_TOOL)).when(reader).projectModelTarget(any(),any(),eq(scope));
        assertThat(projectedDisposition()).isEqualTo("RECONFIRM");
    }
    @Test void invalidBoundSlotIsReconfirmationEvenWhenAuthorizationWouldDeny() throws Exception {
        mutatePersistedState(state -> ((com.fasterxml.jackson.databind.node.ObjectNode)state.path("selectedRefs").get(0).path("slot")).put("slot","EXAM"));
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(false);
        assertThat(projectedDisposition()).isEqualTo("RECONFIRM");
        verify(reader,never()).projectModelTarget(any(),any(),any());
    }

    @Test void aCurrentCandidateAuthorizationRefusalIsRestricted() {
        var current=states.load(turn.getConversation()).state();
        var state=SemanticContextTransitions.waitForSelection(SemanticContextTransitions.begin(current,List.of(query),Scope.CURRENT),3,slot,
                List.of(new Choice("opaque",new Resource(Kind.CLASS,302,"candidate",List.of()))),Instant.now().plusSeconds(120));
        states.write(turn.getConversation(),current.contextVersion(),state);
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(false);
        var projection=service.claimProjection(12L,1,token);
        assertThat(projection.taskReadDisposition()).isEqualTo(TaskReadDisposition.RESTRICTED);
        assertThat(projection.context().choices()).isEmpty();assertThat(projection.context().activeTask()).isEmpty();
        verify(reader,times(1)).authorizeTarget(any(),any(),eq(scope));
    }
    @Test void actorAuthorizationFailureIsNotConvertedIntoAProjectionDisposition() {
        when(policy.current(41L)).thenThrow(new com.lumie.ai.domain.exception.AiException(com.lumie.ai.domain.exception.AiErrorCode.SEMANTIC_ACCESS_DENIED));
        assertThatThrownBy(() -> service.claimProjection(12L,1,token)).isInstanceOf(BusinessException.class);
        verify(reader,never()).projectModelTarget(any(),any(),any());
    }

}
