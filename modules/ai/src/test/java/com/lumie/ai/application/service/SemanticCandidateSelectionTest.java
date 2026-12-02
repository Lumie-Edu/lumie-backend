package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.common.exception.BusinessException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

class SemanticCandidateSelectionTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticStateStore states=new SemanticStateStore();
    private final SemanticDomainReader reader=mock(SemanticDomainReader.class);
    private final SemanticAuthorizationService policy=mock(SemanticAuthorizationService.class);
    private final SemanticExecutionService service=new SemanticExecutionService(mock(SemanticTurnPersistencePort.class),states,new SemanticEvidenceStore(),policy,SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());
    private final AccessScope scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private final SemanticQuery query=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("김민준",false,null),new SemanticQuery.Target("E1",false),0);
    private final PendingSlot slot=new PendingSlot(0,Slot.STUDENT,0);
    private final Resource selected=new Resource(Kind.STUDENT,112,"김민준",List.of("B반"));
    private ChatbotConversation conversation;

    @BeforeEach void initialize() {
        conversation=new ChatbotConversation(41L,"synthetic",Instant.now().plusSeconds(3600));
        ReflectionTestUtils.setField(conversation,"id",3L);
        var state=SemanticContextTransitions.begin(states.load(conversation).state(),List.of(query),Scope.CURRENT);
        state=SemanticContextTransitions.waitForSelection(state,3,slot,List.of(
                new Choice("choice-a",new Resource(Kind.STUDENT,111,"김민준",List.of("A반"))),
                new Choice("choice-b",selected)),Instant.now().plusSeconds(120));
        states.write(conversation,0,state);
        when(policy.current(41L)).thenReturn(scope);
        when(reader.supports(query)).thenReturn(true);
        when(reader.authorizeTarget(eq(query),any(),eq(scope))).thenReturn(true);
    }
    @Test void selectingAnAuthorizedHandleConsumesItWithoutChangingTheOriginalTask() {
        var before=states.load(conversation).state();
        service.selectCandidate(conversation,41L,"choice-b");
        var saved=states.load(conversation).state();
        assertThat(saved.taskId()).isEqualTo(before.taskId());
        assertThat(saved.activeTask()).containsExactly(query);
        assertThat(saved.selectedRefs()).containsExactly(new Binding(slot,selected));
        assertThat(saved.candidateSet()).isNull();
        assertThat(saved.scopeMention()).isEqualTo(Scope.CURRENT);
        assertThat(saved.contextVersion()).isEqualTo(before.contextVersion()+1);
        verify(reader,never()).read(any(),any());
        assertThatThrownBy(() -> service.selectCandidate(conversation,41L,"choice-b")).isInstanceOf(BusinessException.class);
    }
    @Test void rawIdsAndForeignHandlesCannotBecomeSelections() {
        var before=conversation.getContextJson().deepCopy();
        assertThatThrownBy(() -> service.selectCandidate(conversation,41L,"112")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.selectCandidate(conversation,41L,"foreign-choice")).isInstanceOf(BusinessException.class);
        assertThat(conversation.getContextJson()).isEqualTo(before);
    }
    @Test void revokedCandidatesAreRejectedBeforeStateMutation() {
        when(reader.authorizeTarget(eq(query),any(),eq(scope))).thenReturn(false);
        var before=conversation.getContextJson().deepCopy();
        assertThatThrownBy(() -> service.selectCandidate(conversation,41L,"choice-b")).isInstanceOf(BusinessException.class);
        assertThat(conversation.getContextJson()).isEqualTo(before);
    }
    @Test void foreignActorCannotConsumeAnotherOwnersCandidate() {
        var before=conversation.getContextJson().deepCopy();
        assertThatThrownBy(() -> service.selectCandidate(conversation,42L,"choice-b")).isInstanceOf(BusinessException.class);
        assertThat(conversation.getContextJson()).isEqualTo(before);
        verifyNoInteractions(reader);
    }
    @Test void expiredOrVersionMismatchedCandidatesDoNotFallBackToLegacyMappings() {
        var candidate=(ObjectNode)conversation.getContextJson().path("semanticV2").path("candidateSet");
        candidate.put("expiresAt",Instant.EPOCH.toString());
        assertThatThrownBy(() -> service.selectCandidate(conversation,41L,"choice-b")).isInstanceOf(BusinessException.class);
        candidate.put("expiresAt",Instant.now().plusSeconds(120).toString()).put("contextVersion",0);
        assertThatThrownBy(() -> service.selectCandidate(conversation,41L,"choice-b")).isInstanceOf(BusinessException.class);
        assertThat(states.load(conversation).state().selectedRefs()).isEmpty();
    }

    @Test void aResourceOfTheWrongKindCannotOccupyThePendingStudentSlot() {
        ((ObjectNode)conversation.getContextJson().path("semanticV2").path("candidateSet").path("choices").get(1).path("resource")).put("kind","EXAM");
        var before=conversation.getContextJson().deepCopy();
        assertThatThrownBy(() -> service.selectCandidate(conversation,41L,"choice-b")).isInstanceOf(BusinessException.class);
        assertThat(conversation.getContextJson()).isEqualTo(before);
        verify(reader,never()).authorizeTarget(any(),any(),any());
    }
    @Test void anExpiredConversationCannotConsumeACurrentHandle() {
        conversation.renewExpiration(Instant.now().minusSeconds(1));var before=conversation.getContextJson().deepCopy();
        assertThatThrownBy(() -> service.selectCandidate(conversation,41L,"choice-b")).isInstanceOf(BusinessException.class);
        assertThat(conversation.getContextJson()).isEqualTo(before);verifyNoInteractions(reader,policy);
    }
    @Test void unverifiedStoredStateCannotSupplyASelection() {
        conversation.updateContext(mapper.createObjectNode().put("legacy","unverified"));
        assertThatThrownBy(() -> service.selectCandidate(conversation,41L,"choice-b")).isInstanceOf(BusinessException.class);
        verifyNoInteractions(reader,policy);
    }
    @ParameterizedTest @ValueSource(ints={-1,1})
    void anInvalidStoredCandidateTaskCannotBeCommitted(int index) {
        var candidate=(ObjectNode)conversation.getContextJson().path("semanticV2").path("candidateSet");
        ((ObjectNode)candidate.path("slot")).put("taskIndex",index);var before=conversation.getContextJson().deepCopy();
        assertThatThrownBy(() -> service.selectCandidate(conversation,41L,"choice-b")).isInstanceOf(BusinessException.class);
        assertThat(conversation.getContextJson()).isEqualTo(before);verifyNoInteractions(reader,policy);
    }
}
