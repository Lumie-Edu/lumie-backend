package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.common.exception.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

class SemanticExecutionFencingTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticTurnPersistencePort persistence=mock(SemanticTurnPersistencePort.class);
    private final SemanticAuthorizationService policy=mock(SemanticAuthorizationService.class);
    private final SemanticDomainReader reader=mock(SemanticDomainReader.class);
    private final SemanticStateStore states=new SemanticStateStore();
    private final SemanticEvidenceStore documents=new SemanticEvidenceStore();
    private final SemanticExecutionService service=new SemanticExecutionService(persistence,states,documents,policy,SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());
    private final SemanticQuery query=new SemanticQuery.ActiveCount(true);
    private final AccessScope scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private ChatbotConversation conversation;
    private ChatbotTurn turn;
    private String token;
    private ChatbotConversation conversation(long id,long owner) {
        var value=new ChatbotConversation(owner,"fixture",Instant.now().plusSeconds(3600));
        ReflectionTestUtils.setField(value,"id",id);return value;
    }
    private ChatbotTurn turn(ChatbotConversation parent,long owner) {
        var value=new ChatbotTurn(parent,owner,"fixture","hash","question",null,Instant.now().plusSeconds(45));
        ReflectionTestUtils.setField(value,"id",12L);return value;
    }
    @BeforeEach void initialize() {
        conversation=conversation(3,41);turn=turn(conversation,41);token=turn.claim(Instant.now(),Instant.now().plusSeconds(15));
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation));when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(policy.current(41L)).thenReturn(scope);
    }
    @ParameterizedTest @ValueSource(strings={"identity_absent","conversation_absent","conversation_id","conversation_owner","conversation_expired","turn_absent","turn_owner","turn_conversation","turn_conversation_owner"})
    void identitiesAreRecheckedAfterConversationAndTurnLocks(String mismatch) {
        switch(mismatch) {
            case "identity_absent" -> when(persistence.findIdentity(12L)).thenReturn(Optional.empty());
            case "conversation_absent" -> when(persistence.lockConversation(3L,41L)).thenReturn(Optional.empty());
            case "conversation_id" -> when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation(4,41)));
            case "conversation_owner" -> when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation(3,42)));
            case "conversation_expired" -> conversation.renewExpiration(Instant.now().minusSeconds(1));
            case "turn_absent" -> when(persistence.lockTurn(12L)).thenReturn(Optional.empty());
            case "turn_owner" -> when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn(conversation,42)));
            case "turn_conversation" -> when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn(conversation(4,41),41)));
            case "turn_conversation_owner" -> when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn(conversation(3,42),41)));
            default -> throw new IllegalArgumentException("Unknown test case");
        }
        assertThatThrownBy(() -> service.authorizeClaim(12L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(policy,reader);
    }
    @org.junit.jupiter.api.Test
    void theSharedAttemptFenceLocksTheConversationBeforeTheTurn() {
        new SemanticAttemptFence(persistence).lock(12L);

        var order = inOrder(persistence);
        order.verify(persistence).findIdentity(12L);
        order.verify(persistence).lockConversation(3L, 41L);
        order.verify(persistence).lockTurn(12L);
    }

    @ParameterizedTest @ValueSource(strings={"generation","token","lease","deadline","pending"})
    void anUnownedOrExpiredAttemptCannotProjectModelContext(String mismatch) {
        if (mismatch.equals("lease")) ReflectionTestUtils.setField(turn,"leaseUntil",Instant.now().minusSeconds(1));
        if (mismatch.equals("deadline")) ReflectionTestUtils.setField(turn,"deadlineAt",Instant.now().minusSeconds(1));
        if (mismatch.equals("pending")) turn.scheduleRetry(Instant.now().plusSeconds(45));
        int generation=mismatch.equals("generation")?2:turn.getGeneration();String supplied=mismatch.equals("token")?"wrong":token;
        assertThatThrownBy(() -> service.modelContext(12L,generation,supplied)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(policy,reader);
    }
    @ParameterizedTest @ValueSource(strings={"missing","schema","generation","digest","task","context","read_context","plan","draft_schema","draft_context"})
    void aReadCannotUseAStaleOrForeignAttemptDocument(String mismatch) {
        when(reader.supports(query)).thenReturn(true);when(reader.prepare(eq(query),eq(0),eq(scope),any())).thenReturn(Material.ready("active_students",List.of()));
        when(reader.authorize(any(),eq(scope))).thenReturn(true);
        var prepared=service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(query)));
        var original=documents.load(turn).orElseThrow();
        if (mismatch.equals("missing")) turn.clearEvidence();
        else if (mismatch.startsWith("draft_")) {
            var draft = (com.fasterxml.jackson.databind.node.ObjectNode) turn.getEvidenceJson().path("preparedState");
            draft.put(mismatch.equals("draft_schema") ? "schemaVersion" : "contextVersion", 99);
        }
        else if (!mismatch.equals("read_context") && !mismatch.equals("plan")) documents.write(turn,new Document(
                mismatch.equals("schema")?3:2,mismatch.equals("generation")?2:1,mismatch.equals("digest")?"0".repeat(64):original.tokenDigest(),
                mismatch.equals("task")?UUID.randomUUID():original.taskId(),mismatch.equals("context")?original.contextVersion()+1:original.contextVersion(),
                original.prepareFingerprint(),original.planIds(),original.evidence(),null,null,original.notices(),original.preparedState()));
        var request=new Read(1,token,mismatch.equals("read_context")?prepared.contextVersion()+1:prepared.contextVersion(),
                mismatch.equals("plan")?UUID.randomUUID():prepared.plans().getFirst().id(),query,"lookup");
        assertThatThrownBy(() -> service.read(12L,request)).isInstanceOf(BusinessException.class);verify(reader,never()).read(any(),any());
    }
    @org.junit.jupiter.api.Test void staleInitialContextCannotDispatchAnyReader() {
        assertThatThrownBy(() -> service.prepare(12L,new Prepare(1,token,99L,Mode.NEW,Scope.CURRENT,List.of(query)))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(reader);
    }
    @org.junit.jupiter.api.Test void missingOrAmbiguousCapabilityAdaptersCannotPrepareAnExecution() {
        var request=new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(query));
        assertThatThrownBy(() -> service.prepare(12L,request)).isInstanceOf(BusinessException.class);
        when(reader.supports(query)).thenReturn(true);var duplicate=mock(SemanticDomainReader.class);when(duplicate.supports(query)).thenReturn(true);
        var ambiguous=new SemanticExecutionService(persistence,states,documents,policy,SemanticReaderTestFixtures.lookup(reader,duplicate), mapper, new SemanticReadTransactions());
        assertThatThrownBy(() -> ambiguous.prepare(12L,request)).isInstanceOf(BusinessException.class);
        verify(reader,never()).prepare(any(),anyInt(),any(),any());verify(duplicate,never()).prepare(any(),anyInt(),any(),any());
    }
}
