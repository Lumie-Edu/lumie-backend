package com.lumie.app.assistant.semantic;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.adapter.in.scheduling.AcademyAssistantOutboxPublisher;
import com.lumie.ai.adapter.in.scheduling.AcademyAssistantRetentionScheduler;
import com.lumie.ai.adapter.out.persistence.AcademyAssistantConversationJpaRepository;
import com.lumie.ai.adapter.out.persistence.AcademyAssistantOutboxJpaRepository;
import com.lumie.ai.adapter.out.persistence.AcademyAssistantTurnJpaRepository;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.service.AcademyAssistantOutboxService;
import com.lumie.ai.application.service.AcademyAssistantRetentionService;
import com.lumie.ai.application.service.SemanticExecutionService;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantOutbox;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.RlsTenantTransactionBinder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Domain services and lumie_app RLS are real; only autonomous scheduler entrypoints are paused. */
class SemanticMaintenanceDatabaseTest extends SemanticApiTestBase {
    @MockitoBean private AcademyAssistantOutboxPublisher publisher;
    @MockitoBean private AcademyAssistantRetentionScheduler scheduler;
    @Autowired private AcademyAssistantOutboxService recovery;
    @Autowired private com.lumie.ai.application.service.AcademyAssistantTurnService lifecycle;
    @Autowired private AcademyAssistantRetentionService retention;
    @Autowired private SemanticExecutionService execution;
    @Autowired private AcademyAssistantConversationJpaRepository conversations;
    @Autowired private AcademyAssistantTurnJpaRepository turns;
    @Autowired private AcademyAssistantOutboxJpaRepository outbox;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private RlsTenantTransactionBinder binder;
    @Autowired private ObjectMapper mapper;

    @BeforeEach @AfterEach void clearConversations() throws Exception {
        try (var connection=DATABASE.adminConnection();var statement=connection.createStatement()) {
            statement.executeUpdate("DELETE FROM academy_assistant_conversations");
        }
    }
    private <T> T tenant(boolean other,Supplier<T> work) {
        return TenantContextHolder.withinContext(other?"semantic-b":"semantic-a",other?910002L:910001L,work);
    }
    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(transactions).execute(status -> {
            binder.bindRequiredTenantToCurrentTransaction();
            return work.get();
        });
    }
    private AcademyAssistantTurn seed(boolean other,String state,Instant now,boolean expiredConversation) {
        return tenant(other,() -> tx(() -> {
            long actor=other?910201L:910101L;
            var conversation=conversations.saveAndFlush(new AcademyAssistantConversation(actor,UUID.randomUUID().toString(),expiredConversation?now.minusSeconds(1):now.plusSeconds(3600)));
            var turn=new AcademyAssistantTurn(conversation,actor,UUID.randomUUID().toString(),"a".repeat(64),"fixture-private-question",null,
                    state.equals("deadline_expired")?now.minusSeconds(1):now.plusSeconds(state.equals("near_deadline")?5:45));
            String token=turn.claim(now.minusSeconds(30),state.equals("active")?now.plusSeconds(15):now.minusSeconds(5));
            var query=new SemanticQuery.ActiveCount(true);var plan=UUID.randomUUID();
            var scope=new AccessScope(other?910002:910001,actor,"OWNER",List.of(),List.of(),true);
            var result=new Result(query.metric(),query,"active_students",List.of(),new Count(other?1:3),scope,now.minusSeconds(20),true);
            String digest;
            try { digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
            catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
            var document=new Document(2,1,digest,UUID.randomUUID(),0,"prepared",List.of(plan),
                    List.of(new Evidence("legacy-evidence",plan,"legacy-lookup",0,result)),state.equals("active")?null:"completed",state.equals("active")?null:"b".repeat(64),List.of());
            turn.replaceEvidence(mapper.valueToTree(document));
            if (state.equals("completed") || state.equals("corrupt") || state.startsWith("legacy_completed")) {
                turn.complete(mapper.createObjectNode().put("semanticVersion",state.startsWith("legacy_completed")?1:2).put("text","stored final answer"),now.minusSeconds(10));
                ReflectionTestUtils.setField(turn,"attemptToken",token); // historical pre-cleanup completion
            }
            if (state.equals("legacy_completed_no_proof")) turn.clearEvidence();
            if (state.equals("legacy_completed_v1")) turn.replaceEvidence(mapper.createObjectNode().put("legacyProof","retained"));
            if (state.equals("corrupt")) turn.replaceEvidence(mapper.createObjectNode().put("semanticVersion",2).put("privateValue","fixture-sensitive"));
            if (state.equals("failed")) {
                turn.failPermanently(now.minusSeconds(10));
                turn.replaceEvidence(mapper.valueToTree(document));
                ReflectionTestUtils.setField(turn,"attemptToken",token); // pre-cleanup historical row
            }
            var saved=turns.saveAndFlush(turn);
            outbox.saveAndFlush(new AcademyAssistantOutbox(saved,1,UUID.randomUUID(),mapper.createObjectNode().put("turnId",saved.getId().toString())));
            return saved;
        }));
    }
    private AcademyAssistantTurn read(boolean other,Long id) { return tenant(other,() -> tx(() -> turns.findById(id).orElseThrow())); }

    @Test void realRecoveryQueryIsTenantScopedAndDoesNotEmitDuplicateRetryEvents() {
        var now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);var a=seed(false,"expired",now,false);var b=seed(true,"expired",now,false);
        assertThat(tenant(false,() -> recovery.recoverExpiredLeases(now))).isEqualTo(1);
        assertThat(tenant(false,() -> recovery.recoverExpiredLeases(now))).isZero();
        assertThat(read(false,a.getId()).getGeneration()).isEqualTo(2);
        assertThat(read(true,b.getId()).getGeneration()).isEqualTo(1);
        assertThat(tenant(false,() -> tx(() -> turns.findById(b.getId()).isEmpty()))).isTrue();
        try (var connection=DATABASE.adminConnection();var statement=connection.prepareStatement("SELECT count(*),max(generation) FROM academy_assistant_outbox WHERE turn_id=?")) {
            statement.setLong(1,a.getId());try (var rows=statement.executeQuery()) { assertThat(rows.next()).isTrue();assertThat(rows.getInt(1)).isEqualTo(2);assertThat(rows.getInt(2)).isEqualTo(2); }
        } catch (java.sql.SQLException error) { throw new IllegalStateException(error); }
    }
    @Test void automaticRetryKeepsTheOriginalAbsoluteDeadlineInTheRestrictedDatabase() {
        var now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);var original=seed(false,"near_deadline",now,false);
        assertThat(tenant(false,() -> recovery.recoverExpiredLeases(now))).isEqualTo(1);
        var retried=read(false,original.getId());
        assertThat(retried.getGeneration()).isEqualTo(2);assertThat(retried.getStatus()).isEqualTo("PENDING");
        assertThat(retried.getDeadlineAt()).isEqualTo(original.getDeadlineAt());
        assertThat(retried.getAttemptToken()).isNull();assertThat(retried.getEvidenceJson()).isNull();
    }

    @Test void boundedCleanupCompactsOldOutputsDiscardsFailedDataAndLeavesActiveAndOtherTenantUntouched() {
        var now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);var old=seed(false,"completed",now,false);var failed=seed(false,"failed",now,false);
        var active=seed(false,"active",now,false);var expired=seed(false,"completed",now,true);
        var other=seed(true,"completed",now,false);
        int changed=0;boolean more=true;
        for (int iteration=0;iteration<10 && more;iteration++) {
            var batch=tenant(false,() -> retention.sweepBatch(now,1));
            assertThat(batch.compacted()+batch.discarded()+batch.deleted()).isLessThanOrEqualTo(1);
            changed+=batch.compacted()+batch.discarded()+batch.deleted();more=batch.more();
        }
        assertThat(more).isFalse();assertThat(changed).isEqualTo(3);
        var compacted=read(false,old.getId());
        assertThat(compacted.getEvidenceJson().path("documentType").asText()).isEqualTo("output_authorization");
        assertThat(compacted.getEvidenceJson().findValue("values")).isNull();assertThat(compacted.getAttemptToken()==null).isTrue();
        assertThat(compacted.getResponseJson()).isEqualTo(old.getResponseJson());assertThat(compacted.getFinishedAt()).isEqualTo(old.getFinishedAt());
        assertThat(tenant(false,() -> tx(() -> execution.canView(turns.findById(old.getId()).orElseThrow(),910101L)))).isTrue();
        assertThat(read(false,failed.getId()).getEvidenceJson()==null).isTrue();assertThat(read(false,failed.getId()).getAttemptToken()==null).isTrue();
        assertThat(read(false,active.getId()).getEvidenceJson().findValue("values")!=null).isTrue();
        assertThat(read(false,active.getId()).getAttemptToken()!=null).isTrue();
        assertThat(read(true,other.getId()).getEvidenceJson().findValue("values")!=null).isTrue();
        assertThat(tenant(false,() -> tx(() -> turns.findById(expired.getId()).isEmpty()))).isTrue();
    }

    @Test void corruptOldProofIsScrubbedWithoutInventingAuthorityOrDeletingTheStoredAnswer() {
        var now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);var corrupt=seed(false,"corrupt",now,false);
        var result=tenant(false,() -> retention.sweepBatch(now,10));
        assertThat(result.discarded()).isEqualTo(1);
        var cleaned=read(false,corrupt.getId());assertThat(cleaned.getStatus()).isEqualTo("COMPLETED");
        assertThat(cleaned.getEvidenceJson()==null && cleaned.getAttemptToken()==null).isTrue();
        assertThat(cleaned.getResponseJson()).isEqualTo(corrupt.getResponseJson());
        assertThat(tenant(false,() -> tx(() -> execution.canView(turns.findById(corrupt.getId()).orElseThrow(),910101L)))).isFalse();
    }
    @Test void anExpiredProcessingAttemptIsDiscardedButAFreshAttemptIsNot() {
        var now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var expired=seed(false,"deadline_expired",now,false);var active=seed(false,"active",now,false);
        var result=tenant(false,() -> retention.sweepBatch(now,10));
        assertThat(result.discarded()).isEqualTo(1);
        var cleaned=read(false,expired.getId());assertThat(cleaned.getStatus()).isEqualTo("FAILED");
        assertThat(cleaned.getEvidenceJson()==null && cleaned.getAttemptToken()==null).isTrue();
        assertThat(read(false,active.getId()).getStatus()).isEqualTo("PROCESSING");
        assertThat(read(false,active.getId()).getEvidenceJson().findValue("values")!=null).isTrue();
    }
    @Test void expiredWorkerFailureDoesNotReviveOrRepublishTheTurnInTheRestrictedDatabase() {
        var now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);var original=seed(false,"deadline_expired",now,false);
        var event=tenant(false,() -> tx(() -> outbox.findAll().getFirst().getEventId()));
        assertThat(tenant(false,() -> lifecycle.fail(original.getId(),event,1)).status()).isEqualTo("failed");
        var failed=read(false,original.getId());assertThat(failed.getStatus()).isEqualTo("FAILED");
        assertThat(failed.getDeadlineAt()).isEqualTo(original.getDeadlineAt());assertThat(failed.getGeneration()).isEqualTo(1);
        assertThat(failed.getEvidenceJson()).isNull();assertThat(failed.getAttemptToken()).isNull();
        assertThat(tenant(false,() -> tx(() -> outbox.count()))).isEqualTo(1);
    }
    @Test void legacyCompletedTokensAreSelectedWithoutRewritingTheirAnswersOrProofs() {
        var now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var missing=seed(false,"legacy_completed_no_proof",now,false);var legacy=seed(false,"legacy_completed_v1",now,false);
        var other=seed(true,"legacy_completed_v1",now,false);
        var result=tenant(false,() -> retention.sweepBatch(now,10));
        assertThat(result.discarded()).isEqualTo(2);assertThat(result.compacted()).isZero();
        for (var original:List.of(missing,legacy)) {
            var cleaned=read(false,original.getId());assertThat(cleaned.getAttemptToken()).isNull();
            assertThat(cleaned.getStatus()).isEqualTo("COMPLETED");assertThat(cleaned.getResponseJson()).isEqualTo(original.getResponseJson());
            assertThat(cleaned.getEvidenceJson()).isEqualTo(original.getEvidenceJson());assertThat(cleaned.getFinishedAt()).isEqualTo(original.getFinishedAt());
        }
        assertThat(read(true,other.getId()).getAttemptToken()).isNotNull();
    }

}
