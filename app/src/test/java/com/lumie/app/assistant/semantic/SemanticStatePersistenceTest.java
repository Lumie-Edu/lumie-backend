package com.lumie.app.assistant.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.application.service.SemanticContextTransitions;
import com.lumie.ai.application.service.SemanticStateStore;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.common.tenant.RlsTenantTransactionBinder;
import com.lumie.common.tenant.TenantContextHolder;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Real persistence/transaction prerequisite; user-visible acceptance remains the owning Cucumber suite. */
@Tag("integration")
class SemanticStatePersistenceTest extends SemanticApiTestBase {
    private final EntityManager entities;
    private final SemanticTurnPersistencePort persistence;
    private final SemanticStateStore states;
    private final RlsTenantTransactionBinder binder;
    private final TransactionTemplate transactions;

    @Autowired SemanticStatePersistenceTest(EntityManager entities,SemanticTurnPersistencePort persistence,
            SemanticStateStore states,RlsTenantTransactionBinder binder,PlatformTransactionManager manager) {
        this.entities=entities;
        this.persistence=persistence;
        this.states=states;
        this.binder=binder;
        this.transactions=new TransactionTemplate(manager);
    }

    @Test void typedStateSurvivesRealCommitAndIsInvisibleAcrossTenantAndOwner() {
        var query = new SemanticQuery.ExamStatistics(new SemanticQuery.Target("가상 시험",false),
                List.of(new SemanticQuery.Target("가상 A반",false)),new SemanticQuery.ScorePredicate("lt",80));
        Long id = TenantContextHolder.withinContext("semantic-a",SemanticFixtureDatabase.TENANT_A,() -> transactions.execute(status -> {
            binder.bindRequiredTenantToCurrentTransaction();
            var conversation = new AcademyAssistantConversation(910101L,UUID.randomUUID().toString(),Instant.now().plusSeconds(3600));
            entities.persist(conversation);
            var state = SemanticContextTransitions.begin(states.load(conversation).state(),List.of(query));
            states.write(conversation,0,state);
            entities.flush();
            return conversation.getId();
        }));
        TenantContextHolder.withinContext("semantic-a",SemanticFixtureDatabase.TENANT_A,() -> transactions.executeWithoutResult(status -> {
            binder.bindRequiredTenantToCurrentTransaction();
            var conversation = persistence.lockConversation(id,910101L).orElseThrow();
            var loaded = states.load(conversation);
            assertThat(loaded.status()).isEqualTo(SemanticStateStore.LoadStatus.READY);
            assertThat(loaded.state().activeTask()).containsExactly(query);
            assertThat(conversation.getContextVersion()).isEqualTo(1);
            assertThat(persistence.lockConversation(id,910102L)).isEmpty();
        }));
        TenantContextHolder.withinContext("semantic-b",SemanticFixtureDatabase.TENANT_B,() -> transactions.executeWithoutResult(status -> {
            binder.bindRequiredTenantToCurrentTransaction();
            assertThat(persistence.lockConversation(id,910101L)).isEmpty();
        }));
    }

    @Test void lockPortRequiresACallerOwnedTransaction() {
        assertThatThrownBy(() -> persistence.lockConversation(1L,910101L))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
    @Test void selectionCheckpointSurvivesCommitRetriesAndTenantIsolationThenIsMinimizedOnCompletion() {
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        var query=new SemanticQuery.FindExam(new SemanticQuery.Target("가상 시험",false));
        var slot=new com.lumie.ai.application.dto.response.SemanticConversationState.PendingSlot(0,com.lumie.ai.application.dto.response.SemanticConversationState.Slot.EXAM,0);
        var resource=new com.lumie.ai.application.dto.response.SemanticConversationState.Resource(com.lumie.ai.application.dto.response.SemanticConversationState.Kind.EXAM,21,"가상 시험",List.of());
        var receipt=new com.lumie.ai.application.dto.SemanticSelectionReceipt(1,UUID.randomUUID(),UUID.randomUUID(),1,2,"fixture-selection",query,
                new com.lumie.ai.application.dto.response.SemanticConversationState.Binding(slot,resource));
        Long id=TenantContextHolder.withinContext("semantic-a",SemanticFixtureDatabase.TENANT_A,() -> transactions.execute(status -> {
            binder.bindRequiredTenantToCurrentTransaction();
            var conversation=new AcademyAssistantConversation(910101L,UUID.randomUUID().toString(),Instant.now().plusSeconds(3600));
            entities.persist(conversation);
            var turn=new com.lumie.ai.domain.entity.AcademyAssistantTurn(conversation,910101L,UUID.randomUUID().toString(),"f".repeat(64),"선택",null,Instant.now().plusSeconds(120));
            turn.recordSelectionReceipt(mapper.valueToTree(receipt));entities.persist(turn);entities.flush();return turn.getId();
        }));
        TenantContextHolder.withinContext("semantic-a",SemanticFixtureDatabase.TENANT_A,() -> transactions.executeWithoutResult(status -> {
            binder.bindRequiredTenantToCurrentTransaction();
            var turn=persistence.lockTurn(id).orElseThrow();
            assertThat(mapper.convertValue(turn.getSelectionReceiptJson(),com.lumie.ai.application.dto.SemanticSelectionReceipt.class)).isEqualTo(receipt);
            turn.scheduleRetry(Instant.now().plusSeconds(90));
        }));
        TenantContextHolder.withinContext("semantic-a",SemanticFixtureDatabase.TENANT_A,() -> transactions.executeWithoutResult(status -> {
            binder.bindRequiredTenantToCurrentTransaction();
            var turn=persistence.lockTurn(id).orElseThrow();
            assertThat(mapper.convertValue(turn.getSelectionReceiptJson(),com.lumie.ai.application.dto.SemanticSelectionReceipt.class)).isEqualTo(receipt);
            turn.failPermanently(Instant.now());turn.explicitRetry("explicit-retry",Instant.now().plusSeconds(120));
        }));
        TenantContextHolder.withinContext("semantic-b",SemanticFixtureDatabase.TENANT_B,() -> transactions.executeWithoutResult(status -> {
            binder.bindRequiredTenantToCurrentTransaction();assertThat(persistence.lockTurn(id)).isEmpty();
        }));
        TenantContextHolder.withinContext("semantic-a",SemanticFixtureDatabase.TENANT_A,() -> transactions.executeWithoutResult(status -> {
            binder.bindRequiredTenantToCurrentTransaction();
            var turn=persistence.lockTurn(id).orElseThrow();
            assertThat(turn.getGeneration()).isEqualTo(3);
            assertThat(mapper.convertValue(turn.getSelectionReceiptJson(),com.lumie.ai.application.dto.SemanticSelectionReceipt.class)).isEqualTo(receipt);
            assertThat(turn.getSelectionHandle()).isNull();assertThat(turn.getRequestFingerprint()).isEqualTo("f".repeat(64));
            turn.complete(mapper.createObjectNode(),Instant.now());
        }));
        TenantContextHolder.withinContext("semantic-a",SemanticFixtureDatabase.TENANT_A,() -> transactions.executeWithoutResult(status -> {
            binder.bindRequiredTenantToCurrentTransaction();assertThat(persistence.lockTurn(id).orElseThrow().getSelectionReceiptJson()).isNull();
        }));
    }

}
