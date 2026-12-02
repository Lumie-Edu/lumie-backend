package com.lumie.app.chatbot.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Complete;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Mode;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Prepare;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Read;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Template;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.application.service.SemanticContextTransitions;
import com.lumie.ai.application.service.SemanticExecutionService;
import com.lumie.ai.application.service.SemanticStateStore;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.common.tenant.RlsTenantTransactionBinder;
import com.lumie.common.tenant.TenantContextHolder;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Real persistence/transaction prerequisite; user-visible acceptance remains the owning Cucumber suite. */
@Tag("integration")
@TestPropertySource(properties = {
        "app.datasource.primary.hikari.maximum-pool-size=1",
        "app.datasource.primary.hikari.minimum-idle=0",
        "app.datasource.primary.hikari.connection-timeout=3000"
})
class SemanticStatePersistenceTest extends SemanticApiTestBase {
    private final EntityManager entities;
    private final SemanticTurnPersistencePort persistence;
    private final SemanticStateStore states;
    private final RlsTenantTransactionBinder binder;
    private final TransactionTemplate transactions;
    private final SemanticExecutionService execution;

    @Autowired SemanticStatePersistenceTest(EntityManager entities,SemanticTurnPersistencePort persistence,
            SemanticStateStore states,RlsTenantTransactionBinder binder,PlatformTransactionManager manager,
            SemanticExecutionService execution) {
        this.entities=entities;
        this.persistence=persistence;
        this.states=states;
        this.binder=binder;
        this.transactions=new TransactionTemplate(manager);
        this.execution = execution;
    }

    @Test void typedStateSurvivesRealCommitAndIsInvisibleAcrossTenantAndOwner() {
        var query = new SemanticQuery.ExamStatistics(new SemanticQuery.Target("가상 시험",false),
                List.of(new SemanticQuery.Target("가상 A반",false)),new SemanticQuery.ScorePredicate("lt",80));
        Long id = TenantContextHolder.withinContext("semantic-a",SemanticFixtureDatabase.TENANT_A,() -> transactions.execute(status -> {
            binder.bindRequiredTenantToCurrentTransaction();
            var conversation = new ChatbotConversation(910101L,UUID.randomUUID().toString(),Instant.now().plusSeconds(3600));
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

    @Test
    void aRealDomainReadAndCompletionUseOnePrimaryConnectionAtATime() {
        record Attempt(Long turnId, String token) {}
        TenantContextHolder.withinContext("semantic-a", SemanticFixtureDatabase.TENANT_A, () -> {
            var attempt = transactions.execute(status -> {
                binder.bindRequiredTenantToCurrentTransaction();
                var now = Instant.now();
                var conversation = new ChatbotConversation(910101L, UUID.randomUUID().toString(), now.plusSeconds(3600));
                entities.persist(conversation);
                var turn = new ChatbotTurn(conversation, 910101L, UUID.randomUUID().toString(), "f".repeat(64),
                        "현재 재원생 명단", null, now.plusSeconds(45));
                var token = turn.claim(now, now.plusSeconds(15));
                entities.persist(turn);
                return new Attempt(turn.getId(), token);
            });

            var query = new SemanticQuery.ActiveList(true, 0);
            var prepared = execution.prepare(attempt.turnId(),
                    new Prepare(1, attempt.token(), 0L, Mode.NEW, Scope.CURRENT, List.of(query)));
            transactions.executeWithoutResult(status -> {
                binder.bindRequiredTenantToCurrentTransaction();
                var turn = persistence.lockTurn(attempt.turnId()).orElseThrow();
                assertThat(turn.getConversation().getContextVersion()).isZero();
                assertThat(turn.getEvidenceJson().path("preparedState").path("contextVersion").asLong())
                        .isEqualTo(prepared.contextVersion());
            });

            var evidence = execution.read(attempt.turnId(), new Read(1, attempt.token(), prepared.contextVersion(),
                    prepared.plans().getFirst().id(), query, "active-list"));
            assertThat(evidence.values()).isNotNull();
            assertThat(execution.complete(new Complete(attempt.turnId(), 1, attempt.token(), "complete",
                    "completed", List.of(evidence.evidenceId()), Template.EVIDENCE, null)).status())
                    .isEqualTo("completed");
            transactions.executeWithoutResult(status -> {
                binder.bindRequiredTenantToCurrentTransaction();
                var turn = persistence.lockTurn(attempt.turnId()).orElseThrow();
                assertThat(turn.getConversation().getContextVersion()).isEqualTo(prepared.contextVersion() + 1);
                assertThat(turn.getEvidenceJson().path("documentType").asText()).isEqualTo("output_authorization");
                assertThat(turn.getEvidenceJson().has("preparedState")).isFalse();
            });
        });
    }

    @Test
    void previouslyStoredConversationAndAnswerRemainReadableWithoutRewritingTheRows() throws Exception {
        var wireMapper = new ObjectMapper();
        var oldConversation = wireMapper.readTree("""
                {"legacyMetadata":"keep","semanticV2":{"schemaVersion":2,"contextVersion":1,
                 "phase":"COMPLETED","taskId":"08c96032-48db-4dc2-91c5-02c094ebf636",
                 "activeTask":[{"metric":"students.active_count","activeOnly":true}],"selectedRefs":[],
                 "pendingSlots":[],"candidateSet":null,"continuation":null,"plans":[],"lastSuccessfulPlan":[],
                 "referenceTask":{"taskId":null,"bindings":[]},"scopeMention":"current"}}
                """);
        var oldAnswer = wireMapper.readTree("""
                {"semanticVersion":2,"templateCode":"facts","text":"이전에 저장된 재원생 수","count":3}
                """);
        var oldProof = wireMapper.readTree("""
                {"semanticVersion":2,"documentType":"output_authorization","generation":1,
                 "tokenDigest":"%s","completionId":"old-completion","completionFingerprint":"%s",
                 "completionKind":"READ","scopes":[{"query":{"metric":"students.active_count","activeOnly":true},
                 "population":"active_students","references":[],"authorization":{"tenantId":%d,"actorId":910101,
                 "role":"OWNER","classIds":[],"studentIds":[],"complete":true},"asOf":"2026-11-25T09:00:00Z",
                 "complete":true,"disclosureVersion":2}],"notices":[]}
                """.formatted("0".repeat(64), "1".repeat(64), SemanticFixtureDatabase.TENANT_A));

        TenantContextHolder.withinContext("semantic-a", SemanticFixtureDatabase.TENANT_A, () -> {
            long turnId = transactions.execute(status -> {
                binder.bindRequiredTenantToCurrentTransaction();
                var now = Instant.now();
                var conversation = new ChatbotConversation(910101L, UUID.randomUUID().toString(), now.plusSeconds(3600));
                conversation.updateContext(oldConversation);
                entities.persist(conversation);
                var turn = new ChatbotTurn(conversation, 910101L, UUID.randomUUID().toString(), "f".repeat(64),
                        "기존 질문", null, now.plusSeconds(45));
                turn.completeWithAuthorization(oldAnswer, oldProof, now);
                entities.persist(turn);
                return turn.getId();
            });

            transactions.executeWithoutResult(status -> {
                binder.bindRequiredTenantToCurrentTransaction();
                var turn = persistence.lockTurn(turnId).orElseThrow();
                var conversation = turn.getConversation();
                var loaded = states.load(conversation);
                assertThat(loaded.status()).isEqualTo(SemanticStateStore.LoadStatus.READY);
                assertThat(loaded.state().activeTask()).containsExactly(new SemanticQuery.ActiveCount(true));
                assertThat(execution.canView(turn, 910101L)).isTrue();
                assertThat(turn.getResponseJson()).isEqualTo(oldAnswer);
                assertThat(turn.getEvidenceJson()).isEqualTo(oldProof);
                assertThat(conversation.getContextJson()).isEqualTo(oldConversation);

                var rewritten = states.write(conversation, 1L, loaded.state());
                assertThat(rewritten.contextVersion()).isEqualTo(2L);
                assertThat(states.load(conversation).state().activeTask()).isEqualTo(loaded.state().activeTask());
                assertThat(conversation.getContextJson().path("legacyMetadata").asText()).isEqualTo("keep");
            });
        });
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
            var conversation=new ChatbotConversation(910101L,UUID.randomUUID().toString(),Instant.now().plusSeconds(3600));
            entities.persist(conversation);
            var turn=new com.lumie.ai.domain.entity.ChatbotTurn(conversation,910101L,UUID.randomUUID().toString(),"f".repeat(64),"선택",null,Instant.now().plusSeconds(120));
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
