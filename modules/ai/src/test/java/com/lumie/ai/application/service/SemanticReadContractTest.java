package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

class SemanticReadContractTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticTurnPersistencePort persistence=mock(SemanticTurnPersistencePort.class);
    private final SemanticAuthorizationService authorization=mock(SemanticAuthorizationService.class);
    private final SemanticDomainReader reader=mock(SemanticDomainReader.class);
    private final SemanticEvidenceStore documents=new SemanticEvidenceStore();
    private final SemanticQuery query=new SemanticQuery.ActiveCount(true);
    private final AccessScope scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private SemanticExecutionService service;
    private ChatbotTurn turn;
    private String token;

    @BeforeEach void initialize() {
        service=new SemanticExecutionService(persistence,new SemanticStateStore(),documents,authorization,SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());
        var conversation=new ChatbotConversation(41L,"synthetic-conversation",Instant.now().plusSeconds(3600));
        ReflectionTestUtils.setField(conversation,"id",3L);
        turn=new ChatbotTurn(conversation,41L,"synthetic-turn","fingerprint","학원 현황",null,Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(turn,"id",12L);
        token=turn.claim(Instant.now(),Instant.now().plusSeconds(60));
    }

    private Prepared prepared() {
        return prepared(query,Material.ready("active_students",List.of()),Count.class);
    }
    private Prepared prepared(SemanticQuery requested,Material material,Class<? extends Values> type) {
        return prepared(requested, material, type, scope);
    }

    private Prepared prepared(SemanticQuery requested, Material material, Class<? extends Values> type, AccessScope scope) {
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(turn.getConversation()));
        when(authorization.current(41L)).thenReturn(scope);
        when(reader.supports(requested)).thenReturn(true);
        when(reader.valueType(requested)).thenAnswer(call -> type);
        when(reader.prepare(eq(requested),eq(0),eq(scope),any())).thenReturn(material);
        when(reader.authorize(any(),eq(scope))).thenReturn(true);
        when(reader.authorizeCanonical(any(),anyString(),anyList(),eq(scope))).thenReturn(true);
        return service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(requested)));
    }
    private Read readRequest(Prepared prepared) {
        return new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),query,"count-lookup");
    }
    private Result countResult(String metric,SemanticQuery applied,String population) {
        return new Result(metric,applied,population,List.of(),new Count(3),scope,Instant.now(),true);
    }
    private Complete completion(List<String> evidenceIds) {
        return new Complete(12L,1,token,"completion-once","completed",evidenceIds,Template.EVIDENCE,null);
    }

    @Test void readExecutesOnlyTheServerPreparedQueryAndStoresTypedEvidence() {
        var prepared=prepared();
        when(reader.read(any(),eq(scope))).thenReturn(countResult(query.metric(),query,"active_students"));
        var evidence=service.read(12L,readRequest(prepared));
        assertThat(evidence.metric()).isEqualTo("students.active_count");
        assertThat(evidence.values()).isEqualTo(new Count(3));
        assertThat(documents.load(turn).orElseThrow().evidence()).hasSize(1);
    }

    @Test void cannotSubstituteAnotherMetricAfterPreparation() {
        var prepared=prepared();
        var invalid=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),new SemanticQuery.ActiveList(true,0),"forged");
        assertThatThrownBy(() -> service.read(12L,invalid)).isInstanceOf(BusinessException.class);
        verify(reader,never()).read(any(),any());
    }

    @Test void otherPlanOrOldAttemptCannotBeUsed() {
        var prepared=prepared();
        var invalid=new Read(1,token,prepared.contextVersion(),UUID.randomUUID(),query,"forged-plan");
        assertThatThrownBy(() -> service.read(12L,invalid)).isInstanceOf(BusinessException.class);
        var stale=new Read(1,"previous-attempt",prepared.contextVersion(),prepared.plans().getFirst().id(),query,"stale");
        assertThatThrownBy(() -> service.read(12L,stale)).isInstanceOf(BusinessException.class);
        verify(reader,never()).read(any(),any());
    }

    @Test void mismatchedResultMetricOrPopulationNeverBecomesEvidence() {
        var prepared=prepared();
        when(reader.read(any(),eq(scope))).thenReturn(countResult("staff.active_count",query,"active_students"));
        assertThatThrownBy(() -> service.read(12L,readRequest(prepared))).isInstanceOf(BusinessException.class);
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
        when(reader.read(any(),eq(scope))).thenReturn(countResult(query.metric(),query,"assignment_recipients"));
        assertThatThrownBy(() -> service.read(12L,readRequest(prepared))).isInstanceOf(BusinessException.class);
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
    }

    @Test void duplicateReadReturnsSameEvidenceWithoutRecounting() {
        var prepared=prepared();
        when(reader.read(any(),eq(scope))).thenReturn(countResult(query.metric(),query,"active_students"));
        var first=service.read(12L,readRequest(prepared));
        var second=service.read(12L,readRequest(prepared));
        assertThat(second).isEqualTo(first);
        verify(reader,times(1)).read(any(),eq(scope));
    }

    @Test
    void aRetryStartedDuringTheDomainReadCannotPersistOldEvidence() {
        var prepared = prepared();
        var result = countResult(query.metric(), query, "active_students");
        when(reader.read(any(), eq(scope))).thenAnswer(call -> {
            turn.scheduleRetry(Instant.now().plusSeconds(45));
            return result;
        });

        assertThatThrownBy(() -> service.read(12L, readRequest(prepared)))
                .isInstanceOf(BusinessException.class);
        assertThat(turn.getGeneration()).isEqualTo(2);
        assertThat(documents.load(turn)).isEmpty();
    }

    @Test
    void refusesToPersistResultsIfThePreparedPlanChangesDuringTheRead() {
        var prepared = prepared();
        when(reader.read(any(), eq(scope))).thenAnswer(call -> {
            var plan = (com.fasterxml.jackson.databind.node.ObjectNode)
                    turn.getEvidenceJson().path("preparedState").path("plans").get(0);
            plan.put("population", "changed-population");
            return countResult(query.metric(), query, "active_students");
        });
        assertThatThrownBy(() -> service.read(12L, readRequest(prepared)))
                .isInstanceOf(BusinessException.class);
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
    }

    @Test
    void concurrentReadReturnsEvidenceAlreadyStoredForTheSamePlan() {
        var prepared = prepared();
        var result = countResult(query.metric(), query, "active_students");
        var planId = prepared.plans().getFirst().id();
        when(reader.read(any(), eq(scope))).thenAnswer(call -> {
            var document = documents.load(turn).orElseThrow();
            var prior = new Evidence("first-read", planId, "parallel", 0, result);
            documents.write(turn, document.withEvidence(List.of(prior)));
            return result;
        });
        assertThat(service.read(12L, readRequest(prepared)).evidenceId()).isEqualTo("first-read");
        assertThat(documents.load(turn).orElseThrow().evidence()).hasSize(1);
    }

    @Test
    void anInFlightDocumentFromBeforeStagedPreparationRemainsReadable() {
        var prepared = prepared();
        var document = documents.load(turn).orElseThrow();
        var persistedState = document.preparedState();
        var stateStore = new SemanticStateStore();
        stateStore.write(turn.getConversation(), 0L, persistedState);
        documents.write(turn, new Document(2, document.generation(), document.tokenDigest(), document.taskId(),
                document.contextVersion(), document.prepareFingerprint(), document.planIds(), List.of(),
                null, null, document.notices()));
        var result = countResult(query.metric(), query, "active_students");
        when(reader.read(any(), eq(scope))).thenReturn(result);
        when(reader.render(result)).thenReturn("official answer");

        var evidence = service.read(12L, readRequest(prepared));
        var receipt = service.complete(completion(List.of(evidence.evidenceId())));

        assertThat(receipt.status()).isEqualTo("completed");
        assertThat(turn.getConversation().getContextVersion()).isEqualTo(prepared.contextVersion() + 1);
        assertThat(documents.loadOutput(turn)).isPresent();
    }

    @Test void duplicatePrepareCannotReplaceTheOriginalPlan() {
        var first=prepared();
        var second=service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(query)));
        assertThat(second).isEqualTo(first);
        verify(reader,times(1)).prepare(eq(query),eq(0),eq(scope),any());
    }
    @ParameterizedTest @ValueSource(strings={"query","mode","scope","context"})
    void changedPrepareReplayCannotReuseTheOriginalExecution(String change) {
        prepared();var before=turn.getEvidenceJson().deepCopy();var context=turn.getConversation().getContextJson();
        var replay=new Prepare(1,token,change.equals("context")?1L:0L,
                change.equals("mode")?Mode.REPEAT:Mode.NEW,change.equals("scope")?Scope.OTHER:Scope.CURRENT,
                List.of(change.equals("query")?new SemanticQuery.ActiveList(true,0):query));
        assertThatThrownBy(() -> service.prepare(12L,replay)).isInstanceOf(BusinessException.class);
        assertThat(turn.getEvidenceJson()).isEqualTo(before);assertThat(turn.getConversation().getContextJson()).isEqualTo(context);
        verify(reader,times(1)).prepare(eq(query),eq(0),eq(scope),any());verify(reader,never()).read(any(),any());
    }
    @Test void equalSizedButDifferentEvidenceIdsCannotCompleteAStoredResult() {
        var prepared=prepared();var result=countResult(query.metric(),query,"active_students");when(reader.read(any(),eq(scope))).thenReturn(result);
        service.read(12L,readRequest(prepared));var before=turn.getEvidenceJson().deepCopy();
        assertThatThrownBy(() -> service.complete(completion(List.of("different-evidence")))).isInstanceOf(BusinessException.class);
        assertThat(turn.getResponseJson()).isNull();assertThat(turn.getEvidenceJson()).isEqualTo(before);verify(reader,never()).render(any());
    }
    @Test void aRoleReductionCannotPublishPreviouslyReadOwnerEvidence() {
        var prepared=prepared();var result=countResult(query.metric(),query,"active_students");when(reader.read(any(),eq(scope))).thenReturn(result);
        var evidence=service.read(12L,readRequest(prepared));var before=turn.getEvidenceJson().deepCopy();
        var restricted=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(111L),true);
        when(authorization.current(41L)).thenReturn(restricted);
        assertThatThrownBy(() -> service.complete(completion(List.of(evidence.evidenceId())))).isInstanceOf(BusinessException.class);
        assertThat(turn.getResponseJson()).isNull();assertThat(turn.getEvidenceJson()).isEqualTo(before);verify(reader,never()).render(any());
    }
    @Test void completionRejectsCallerInventedEvidence() {
        prepared();
        assertThatThrownBy(() -> service.complete(completion(List.of("invented-evidence")))).isInstanceOf(BusinessException.class);
        assertThat(turn.getStatus()).isEqualTo("PROCESSING");
        assertThat(turn.getResponseJson()).isNull();
    }
    @Test void anUnresolvedStoredPlanCannotBeSilentlyOmittedFromTheAnswer() {
        var prepared=prepared();when(reader.read(any(),eq(scope))).thenReturn(countResult(query.metric(),query,"active_students"));
        var evidence=service.read(12L,readRequest(prepared));var doc=documents.load(turn).orElseThrow();
        documents.write(turn,new Document(2,doc.generation(),doc.tokenDigest(),doc.taskId(),doc.contextVersion(),doc.prepareFingerprint(),
                List.of(prepared.plans().getFirst().id(),UUID.randomUUID()),doc.evidence(),null,null,doc.notices(),doc.preparedState()));
        var before=turn.getEvidenceJson().deepCopy();var context=turn.getConversation().getContextJson();
        assertThatThrownBy(() -> service.complete(new Complete(12L,1,token,"completion","completed",List.of(evidence.evidenceId()),Template.UNAVAILABLE,null)))
                .isInstanceOf(BusinessException.class);
        assertThat(turn.getResponseJson()).isNull();assertThat(turn.getEvidenceJson()).isEqualTo(before);
        assertThat(turn.getConversation().getContextJson()).isEqualTo(context);assertThat(turn.getStatus()).isEqualTo("PROCESSING");
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> inconsistentPlanLedgers() {
        return java.util.stream.Stream.of("prepare","read","complete").flatMap(operation ->
                java.util.stream.Stream.of("drop_unread","substitute_unread","duplicate_completed","extra_unknown","reorder")
                        .map(change -> org.junit.jupiter.params.provider.Arguments.of(operation,change)));
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("inconsistentPlanLedgers")
    void everyLiveEntryPointRequiresTheSameCanonicalPlanLedger(String operation,String change) {
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(turn.getConversation()));
        when(authorization.current(41L)).thenReturn(scope);when(reader.supports(any())).thenReturn(true);when(reader.authorize(any(),eq(scope))).thenReturn(true);
        var second=new SemanticQuery.ActiveList(true,0);var queries=List.<SemanticQuery>of(query,second);
        when(reader.prepare(eq(query),eq(0),eq(scope),any())).thenReturn(Material.ready("active_students",List.of()));
        when(reader.prepare(eq(second),eq(1),eq(scope),any())).thenReturn(Material.ready("active_students",List.of()));
        when(reader.valueType(query)).thenAnswer(call -> Count.class);
        var request=new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,queries);
        var prepared=service.prepare(12L,request);var readRequest=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),query,"first-read");
        var result=countResult(query.metric(),query,"active_students");when(reader.read(any(),eq(scope))).thenReturn(result);when(reader.render(result)).thenReturn("official count 3");
        var evidence=service.read(12L,readRequest);var doc=documents.load(turn).orElseThrow();
        var first=doc.planIds().get(0);var unread=doc.planIds().get(1);
        var changed=switch(change) {
            case "drop_unread" -> List.of(first);
            case "substitute_unread" -> List.of(first,UUID.randomUUID());
            case "duplicate_completed" -> List.of(first,first);
            case "extra_unknown" -> List.of(first,unread,UUID.randomUUID());
            case "reorder" -> List.of(unread,first);
            default -> throw new IllegalArgumentException("Unknown fixture");
        };
        documents.write(turn,new Document(2,doc.generation(),doc.tokenDigest(),doc.taskId(),doc.contextVersion(),doc.prepareFingerprint(),changed,doc.evidence(),null,null,doc.notices(),doc.preparedState()));
        var before=turn.getEvidenceJson().deepCopy();var context=turn.getConversation().getContextJson();
        assertThatThrownBy(() -> {
            switch(operation) {
                case "prepare" -> service.prepare(12L,request);
                case "read" -> service.read(12L,readRequest);
                case "complete" -> service.complete(completion(List.of(evidence.evidenceId())));
                default -> throw new IllegalArgumentException("Unknown fixture");
            }
        }).isInstanceOf(BusinessException.class);
        assertThat(turn.getEvidenceJson()).isEqualTo(before);assertThat(turn.getConversation().getContextJson()).isEqualTo(context);
        assertThat(turn.getResponseJson()).isNull();assertThat(turn.getStatus()).isEqualTo("PROCESSING");
        verify(reader,times(1)).read(any(),eq(scope));
    }
    @Test void noEvidenceCannotBeRenderedAsVerifiedFacts() {
        prepared();
        assertThatThrownBy(() -> service.complete(completion(List.of()))).isInstanceOf(BusinessException.class);
        assertThat(turn.getResponseJson()).isNull();assertThat(turn.getStatus()).isEqualTo("PROCESSING");
    }
    @ParameterizedTest @ValueSource(strings={"outcome","duplicate_ids","CLARIFICATION","UNSUPPORTED","LIMITED"})
    void completionCannotMislabelOrDuplicateStoredEvidence(String invalid) {
        var prepared=prepared();var result=countResult(query.metric(),query,"active_students");when(reader.read(any(),eq(scope))).thenReturn(result);
        var evidence=service.read(12L,readRequest(prepared));
        var ids=invalid.equals("duplicate_ids")?List.of(evidence.evidenceId(),evidence.evidenceId()):List.of(evidence.evidenceId());
        var template=invalid.equals("outcome") || invalid.equals("duplicate_ids")?Template.EVIDENCE:Template.valueOf(invalid);
        var request=new Complete(12L,1,token,"reject-completion",invalid.equals("outcome")?"failed":"completed",ids,template,"untrusted caller text");
        assertThatThrownBy(() -> service.complete(request)).isInstanceOf(BusinessException.class);
        assertThat(turn.getResponseJson()).isNull();verify(reader,never()).render(any());
        assertThat(documents.load(turn).orElseThrow().evidence()).hasSize(1);
    }

    @Test void completionRendersOnlyStoredFactsAndIsIdempotent() {
        var prepared=prepared();
        var result=countResult(query.metric(),query,"active_students");
        when(reader.read(any(),eq(scope))).thenReturn(result);
        when(reader.render(result)).thenReturn("활성 학생은 3명입니다.");
        var evidence=service.read(12L,readRequest(prepared));
        var first=service.complete(completion(List.of(evidence.evidenceId())));
        var second=service.complete(completion(List.of(evidence.evidenceId())));
        assertThat(first).isEqualTo(second);
        assertThat(turn.getStatus()).isEqualTo("COMPLETED");
        assertThat(turn.getResponseJson().path("text").asText()).contains("3명");
        assertThat(turn.getEvidenceJson().findValue("values")).isNull();
        assertThat(turn.getEvidenceJson().path("documentType").asText()).isEqualTo("output_authorization");
        assertThat(turn.getAttemptToken()).isNull();
        verify(reader,times(1)).render(result);
    }
    @ParameterizedTest @ValueSource(strings={"generation","token","id","facts","template"})
    void completedOutputRejectsAnyChangedReplayWithoutChangingStoredData(String change) {
        var prepared=prepared();var result=countResult(query.metric(),query,"active_students");
        when(reader.read(any(),eq(scope))).thenReturn(result);when(reader.render(result)).thenReturn("official answer");
        var evidence=service.read(12L,readRequest(prepared));var original=completion(List.of(evidence.evidenceId()));
        service.complete(original);var proof=turn.getEvidenceJson().deepCopy();var response=turn.getResponseJson().deepCopy();
        var altered=new Complete(12L,change.equals("generation")?2:1,change.equals("token")?"wrong-token":token,
                change.equals("id")?"other-completion":"completion-once","completed",
                change.equals("facts")?List.of("invented"):original.evidenceIds(),change.equals("template")?Template.UNAVAILABLE:Template.EVIDENCE,null);
        assertThatThrownBy(() -> service.complete(altered)).isInstanceOf(BusinessException.class);
        assertThat(turn.getEvidenceJson()).isEqualTo(proof);assertThat(turn.getResponseJson()).isEqualTo(response);
        verify(reader,times(1)).read(any(),eq(scope));verify(reader,times(1)).render(result);
    }
    @Test void exactReplayAndHistoryStillRequireCurrentActorCoverage() {
        var prepared=prepared();var result=countResult(query.metric(),query,"active_students");
        when(reader.read(any(),eq(scope))).thenReturn(result);when(reader.render(result)).thenReturn("official answer");
        var evidence=service.read(12L,readRequest(prepared));var request=completion(List.of(evidence.evidenceId()));service.complete(request);
        when(authorization.current(41L)).thenReturn(new AccessScope(7,42,"OWNER",List.of(),List.of(),true));
        assertThatThrownBy(() -> service.complete(request)).isInstanceOf(BusinessException.class);
        assertThat(service.canView(turn,41L)).isFalse();assertThat(service.canView(turn,42L)).isFalse();
        assertThat(turn.getStatus()).isEqualTo("COMPLETED");
    }
    @Test void canonicalPermissionRevocationBlocksHistoryEvenWhenActorScopeStillCoversIt() {
        var prepared=prepared();var result=countResult(query.metric(),query,"active_students");
        when(reader.read(any(),eq(scope))).thenReturn(result);when(reader.render(result)).thenReturn("official answer");
        var evidence=service.read(12L,readRequest(prepared));var request=completion(List.of(evidence.evidenceId()));service.complete(request);
        when(reader.authorizeCanonical(any(),anyString(),anyList(),eq(scope))).thenReturn(false);
        assertThat(service.canView(turn,41L)).isFalse();
        assertThatThrownBy(() -> service.complete(request)).isInstanceOf(BusinessException.class);
    }
    @Test void aResultCannotChangeThePreparedPageEvenWithTheSameMetric() {
        var requested=new SemanticQuery.ActiveList(true,0);var prepared=prepared(requested,Material.ready("active_students",List.of()),Students.class);
        var values=new Students(List.of(),0,1,1,50,false,false);
        when(reader.read(any(),eq(scope))).thenReturn(new Result(requested.metric(),new SemanticQuery.ActiveList(true,1),"active_students",List.of(),values,scope,Instant.now(),true));
        assertThatThrownBy(() -> service.read(12L,new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),requested,"changed-page"))).isInstanceOf(BusinessException.class);
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
    }
    @Test void aReadCompletionCannotBeReplayedAsANoReadConclusion() {
        var prepared=prepared();var result=countResult(query.metric(),query,"active_students");
        when(reader.read(any(),eq(scope))).thenReturn(result);when(reader.render(result)).thenReturn("official answer");
        var evidence=service.read(12L,readRequest(prepared));service.complete(completion(List.of(evidence.evidenceId())));
        assertThatThrownBy(() -> service.conclude(12L,new Conclude(1,token,turn.getConversation().getContextVersion(),"completion-once",Template.CLARIFICATION,Scope.CURRENT,Disposition.RESET_TASK))).isInstanceOf(BusinessException.class);
    }
    @Test void exactLegacyCompletedReadReplayCompactsPayloadWithoutRerenderingTheAnswer() {
        var prepared=prepared();var result=countResult(query.metric(),query,"active_students");
        when(reader.read(any(),eq(scope))).thenReturn(result);when(reader.render(result)).thenReturn("official answer");
        var evidence=service.read(12L,readRequest(prepared));var attempt=documents.load(turn).orElseThrow();
        var request=completion(List.of(evidence.evidenceId()));service.complete(request);
        var answer=turn.getResponseJson().deepCopy();var finished=turn.getFinishedAt();
        String fingerprint=turn.getEvidenceJson().path("completionFingerprint").asText();
        documents.write(turn,new Document(2,attempt.generation(),attempt.tokenDigest(),attempt.taskId(),turn.getConversation().getContextVersion(),
                attempt.prepareFingerprint(),attempt.planIds(),attempt.evidence(),request.completionId(),fingerprint,attempt.notices()));
        ReflectionTestUtils.setField(turn,"attemptToken",token);
        assertThat(service.canView(turn,41L)).isTrue();
        when(reader.authorize(any(),eq(scope))).thenReturn(false);assertThat(service.canView(turn,41L)).isFalse();
        when(reader.authorize(any(),eq(scope))).thenReturn(true);
        assertThat(service.complete(request).status()).isEqualTo("completed");
        assertThat(turn.getEvidenceJson().path("documentType").asText()).isEqualTo("output_authorization");
        assertThat(turn.getEvidenceJson().findValue("values")).isNull();assertThat(turn.getAttemptToken()==null).isTrue();
        assertThat(turn.getResponseJson()).isEqualTo(answer);assertThat(turn.getFinishedAt()).isEqualTo(finished);
        verify(reader,times(1)).render(result);
    }
    @ParameterizedTest @ValueSource(strings={"generation","digest","id","fingerprint"})
    void changedLegacyReadCompletionMetadataCannotReplaceTheStoredAnswer(String change) {
        var prepared=prepared();var result=countResult(query.metric(),query,"active_students");
        when(reader.read(any(),eq(scope))).thenReturn(result);when(reader.render(result)).thenReturn("official answer");
        var evidence=service.read(12L,readRequest(prepared));var attempt=documents.load(turn).orElseThrow();
        var request=completion(List.of(evidence.evidenceId()));service.complete(request);var answer=turn.getResponseJson().deepCopy();
        var fingerprint=turn.getEvidenceJson().path("completionFingerprint").asText();
        documents.write(turn,new Document(2,change.equals("generation")?2:1,change.equals("digest")?"0".repeat(64):attempt.tokenDigest(),attempt.taskId(),turn.getConversation().getContextVersion(),
                attempt.prepareFingerprint(),attempt.planIds(),attempt.evidence(),change.equals("id")?"other":request.completionId(),change.equals("fingerprint")?"0".repeat(64):fingerprint,attempt.notices()));
        var stored=turn.getEvidenceJson().deepCopy();
        assertThatThrownBy(() -> service.complete(request)).isInstanceOf(BusinessException.class);
        assertThat(turn.getEvidenceJson()).isEqualTo(stored);assertThat(turn.getResponseJson()).isEqualTo(answer);
    }
    @ParameterizedTest @ValueSource(strings={"status","stored_generation"})
    void aFinalProofCannotAuthorizeAChangedUnderlyingTurn(String change) {
        var prepared=prepared();var result=countResult(query.metric(),query,"active_students");
        when(reader.read(any(),eq(scope))).thenReturn(result);when(reader.render(result)).thenReturn("official answer");
        var evidence=service.read(12L,readRequest(prepared));var request=completion(List.of(evidence.evidenceId()));service.complete(request);
        var before=turn.getEvidenceJson().deepCopy();
        if(change.equals("status")) ReflectionTestUtils.setField(turn,"status",ChatbotTurn.Status.PROCESSING);else ReflectionTestUtils.setField(turn,"generation",2);
        assertThatThrownBy(() -> service.complete(request)).isInstanceOf(BusinessException.class);assertThat(turn.getEvidenceJson()).isEqualTo(before);
    }
    @ParameterizedTest @ValueSource(strings={"lookup_reuse","stored_overflow"})
    void independentPlansCannotShareLookupIdentityOrOverflowStoredEvidence(String mismatch) {
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(turn.getConversation()));
        when(authorization.current(41L)).thenReturn(scope);when(reader.supports(any())).thenReturn(true);when(reader.authorize(any(),eq(scope))).thenReturn(true);
        var second=new SemanticQuery.ActiveList(true,0);
        when(reader.prepare(eq(query),eq(0),eq(scope),any())).thenReturn(Material.ready("active_students",List.of()));
        when(reader.prepare(eq(second),eq(1),eq(scope),any())).thenReturn(Material.ready("active_students",List.of()));
        when(reader.valueType(query)).thenAnswer(call->Count.class);
        var prepared=service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(query,second)));
        when(reader.read(any(),eq(scope))).thenReturn(countResult(query.metric(),query,"active_students"));
        service.read(12L,new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),query,"shared-lookup"));
        if(mismatch.equals("stored_overflow")) {
            var doc=documents.load(turn).orElseThrow();var first=doc.evidence().getFirst();
            var duplicate=new Evidence("other-id",first.planId(),"other-lookup",first.taskIndex(),first.result());
            documents.write(turn,new Document(2,doc.generation(),doc.tokenDigest(),doc.taskId(),doc.contextVersion(),doc.prepareFingerprint(),doc.planIds(),List.of(first,duplicate),null,null,doc.notices(),doc.preparedState()));
        }
        var read=new Read(1,token,prepared.contextVersion(),prepared.plans().get(1).id(),second,mismatch.equals("lookup_reuse")?"shared-lookup":"third-lookup");
        assertThatThrownBy(() -> service.read(12L,read)).isInstanceOf(BusinessException.class);verify(reader,times(1)).read(any(),eq(scope));
    }

    @Test void scopeRevocationBlocksReadWithoutRunningTheDomainQuery() {
        var prepared=prepared();
        when(reader.authorize(any(),eq(scope))).thenReturn(false);
        assertThatThrownBy(() -> service.read(12L,readRequest(prepared))).isInstanceOf(BusinessException.class);
        verify(reader,never()).read(any(),any());
    }

    @Test void roleScopeChangeInvalidatesThePreparedAuthorityBeforeReading() {
        var prepared=prepared();
        var instructor=new AccessScope(7,41,"INSTRUCTOR",List.of(21L),List.of(111L),true);
        when(authorization.current(41L)).thenReturn(instructor);
        when(reader.authorize(any(),eq(instructor))).thenReturn(true);
        assertThatThrownBy(() -> service.read(12L,readRequest(prepared))).isInstanceOf(BusinessException.class);
        verify(reader,never()).read(any(),any());
    }

    @Test void foreignScopePrepareReplayStaysLimitedAndDoesNotDispatchADomainReader() {
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(turn.getConversation()));
        when(authorization.current(41L)).thenReturn(scope);
        var request=new Prepare(1,token,0L,Mode.NEW,Scope.OTHER,List.of(query));
        assertThat(service.prepare(12L,request).status()).isEqualTo("limited");
        assertThat(service.prepare(12L,request).status()).isEqualTo("limited");
        verifyNoInteractions(reader);
    }

    @Test
    void revocationAfterTheDomainReadCannotPersistAResult() {
        var prepared = prepared();
        when(reader.read(any(), eq(scope))).thenAnswer(call -> {
            when(reader.authorize(any(), eq(scope))).thenReturn(false);
            return countResult(query.metric(), query, "active_students");
        });

        assertThatThrownBy(() -> service.read(12L, readRequest(prepared))).isInstanceOf(BusinessException.class);
        verify(reader).read(any(), eq(scope));
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
        assertThat(turn.getResponseJson()).isNull();
    }

    @Test
    void losingAStudentDuringTheReadCannotStoreThatStudentsNameEvenWithTheSameClassStamp() {
        var teacher = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(301L), List.of(21L, 22L), true);
        var reduced = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(301L), List.of(21L), true);
        var requested = new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반", false), 0);
        var refs = List.of(new Binding(new PendingSlot(0, Slot.CLASS, 0), new Resource(Kind.CLASS, 301L, "A반", List.of())));
        String population = "current_class_members";
        var prepared = prepared(requested, Material.ready(population, refs), Students.class, teacher);
        assertThat(reduced.stamp()).isEqualTo(teacher.stamp());
        when(reader.authorize(any(), eq(reduced))).thenReturn(true);
        when(reader.read(any(), eq(teacher))).thenAnswer(call -> {
            when(authorization.current(41L)).thenReturn(reduced);
            return new Result(requested.metric(), requested, population, refs,
                    new Students(List.of(new StudentRow(21L, "현재 학생", true), new StudentRow(22L, "권한 변경 학생", true)),
                            2, 0, 0, 50, false, false),
                    teacher, Instant.now(), true);
        });

        var request = new Read(1, token, prepared.contextVersion(), prepared.plans().getFirst().id(), requested, "roster");
        assertThatThrownBy(() -> service.read(12L, request)).isInstanceOf(BusinessException.class);
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
        assertThat(turn.getEvidenceJson().toString()).doesNotContain("권한 변경 학생");
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner", "owner_with_unrequested_roster", "instructor", "instructor_count_mismatch", "union_count_mismatch"})
    void classCountsRequireTheProperAggregateOrAuthorizedStudentFootprint(String variant) {
        boolean instructor = variant.startsWith("instructor");
        boolean union = variant.startsWith("union");
        var readerScope = instructor
                ? new AccessScope(7L, 41L, "INSTRUCTOR", List.of(301L), List.of(21L, 22L), true) : scope;
        var target = new SemanticQuery.Target("A반", false);
        SemanticQuery requested = union ? new SemanticQuery.DistinctStudents(List.of(target))
                : new SemanticQuery.ClassMembers(target, 0, true);
        var refs = List.of(new Binding(new PendingSlot(0, union ? Slot.CLASSES : Slot.CLASS, 0),
                new Resource(Kind.CLASS, 301L, "A반", List.of())));
        String population = union ? "class_union" : "current_class_members";
        var prepared = prepared(requested, Material.ready(population, refs), Count.class, readerScope);
        var applied = new AccessScope(7L, 41L, readerScope.role(), List.of(301L),
                variant.equals("owner") ? List.of() : List.of(21L, 22L), true);
        var count = new Count(variant.endsWith("mismatch") ? 3L : 2L);
        when(reader.read(any(), eq(readerScope))).thenReturn(new Result(requested.metric(), requested, population,
                refs, count, applied, Instant.now(), true));
        var request = new Read(1, token, prepared.contextVersion(), prepared.plans().getFirst().id(), requested, "count");

        if (variant.equals("owner") || variant.equals("instructor")) {
            assertThat(service.read(12L, request).values()).isEqualTo(count);
            assertThat(documents.load(turn).orElseThrow().evidence()).hasSize(1);
        } else {
            assertThatThrownBy(() -> service.read(12L, request)).isInstanceOf(BusinessException.class);
            assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
        }
    }

    @Test void historicalFactsUseCurrentPermissionCoverageRatherThanAnOldRoleName() {
        var prepared=prepared();
        var result=countResult(query.metric(),query,"active_students");
        when(reader.read(any(),eq(scope))).thenReturn(result);
        when(reader.render(result)).thenReturn("활성 학생은 3명입니다.");
        var evidence=service.read(12L,readRequest(prepared));
        var manager=new AccessScope(7,41,"MANAGER",List.of(),List.of(),true);
        when(authorization.current(41L)).thenReturn(manager);
        when(reader.authorize(any(),eq(manager))).thenReturn(true);
        when(reader.authorizeCanonical(any(),anyString(),anyList(),eq(manager))).thenReturn(true);
        assertThat(service.complete(completion(List.of(evidence.evidenceId()))).status()).isEqualTo("completed");
        assertThat(service.canView(turn,41L)).isTrue();
    }

    @Test void wrongValueVariantIsRejectedBeforeItBecomesEvidence() {
        var prepared=prepared();
        when(reader.read(any(),eq(scope))).thenReturn(new Result(query.metric(),query,"active_students",List.of(),
                new Students(List.of(),0,0,0,50,false,false),scope,Instant.now(),true));
        assertThatThrownBy(() -> service.read(12L,readRequest(prepared))).isInstanceOf(BusinessException.class);
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={"null","tenant","actor","role","duplicate_classes","duplicate_students","aggregate_scope","time","result","type"})
    void malformedAppliedAuthorityCannotBecomeAggregateEvidence(String mismatch) {
        var prepared=prepared();
        AccessScope applied=switch(mismatch) {
            case "null" -> null;
            case "tenant" -> new AccessScope(8,41,"OWNER",List.of(),List.of(),true);
            case "actor" -> new AccessScope(7,42,"OWNER",List.of(),List.of(),true);
            case "role" -> new AccessScope(7,41,"MANAGER",List.of(),List.of(),true);
            case "duplicate_classes" -> new AccessScope(7,41,"OWNER",List.of(301L,301L),List.of(),true);
            case "duplicate_students" -> new AccessScope(7,41,"OWNER",List.of(),List.of(1L,1L),true);
            case "aggregate_scope" -> new AccessScope(7,41,"OWNER",List.of(301L),List.of(),true);
            default -> scope;
        };
        var result=new Result(query.metric(),query,"active_students",List.of(),new Count(3),applied,mismatch.equals("time")?null:Instant.now(),true);
        when(reader.read(any(),eq(scope))).thenReturn(mismatch.equals("result")?null:result);
        if (mismatch.equals("type")) when(reader.valueType(query)).thenReturn(null);
        assertThatThrownBy(() -> service.read(12L,readRequest(prepared))).isInstanceOf(BusinessException.class);
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();assertThat(turn.getResponseJson()).isNull();
    }
    @ParameterizedTest @ValueSource(strings={"valid","total","row","duplicates","class","incomplete","resources"})
    void rosterValuesMustExactlyMatchTheirAppliedClassAndSubjectFootprint(String mismatch) {
        var requested=new SemanticQuery.ClassMembers(new SemanticQuery.Target("class",false),0);
        var refs=List.of(new Binding(new PendingSlot(0,Slot.CLASS,0),new Resource(Kind.CLASS,301,"class",List.of())));
        var prepared=prepared(requested,Material.ready("current_class_members",refs),Students.class);
        var applied=new AccessScope(7,41,"OWNER",List.of(mismatch.equals("class")?302L:301L),List.of(1L,2L),!mismatch.equals("incomplete"));
        var rows=List.of(new StudentRow(1L,"one",true),new StudentRow(mismatch.equals("row")?3L:mismatch.equals("duplicates")?1L:2L,"two",true));
        var values=new Students(rows,mismatch.equals("total")?3:2,0,0,50,false,false);
        var returned=mismatch.equals("resources")?List.of(new Binding(new PendingSlot(0,Slot.CLASS,0),new Resource(Kind.CLASS,302,"other",List.of()))):refs;
        when(reader.read(any(),eq(scope))).thenReturn(new Result(requested.metric(),requested,"current_class_members",returned,values,applied,Instant.now(),true));
        var request=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),requested,"roster");
        if (mismatch.equals("valid")) assertThat(service.read(12L,request).values()).isEqualTo(values);
        else {
            assertThatThrownBy(() -> service.read(12L,request)).isInstanceOf(BusinessException.class);
            assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
        }
    }
    @ParameterizedTest @ValueSource(strings={"valid","subject","subject_null","total","exam","footprint"})
    void aStudentScoreHistoryCannotBorrowAnotherStudentOrExam(String mismatch) {
        var requested=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("student",false,null),new SemanticQuery.Target("exam",false),0);
        var refs=List.of(new Binding(new PendingSlot(0,Slot.STUDENT,0),new Resource(Kind.STUDENT,42,"student",List.of())),new Binding(new PendingSlot(0,Slot.EXAM,0),new Resource(Kind.EXAM,501,"exam",List.of())));
        var prepared=prepared(requested,Material.ready("student_exam_results",refs),StudentScores.class);
        var applied=new AccessScope(7,41,"OWNER",List.of(),List.of(mismatch.equals("footprint")?43L:42L),true);
        Long subject=mismatch.equals("subject_null")?null:mismatch.equals("subject")?43L:42L;
        var values=new StudentScores(subject,"student",List.of(new ScoreRow(mismatch.equals("exam")?502L:501L,"exam",80,2,true,"GRADED",null)),mismatch.equals("total")?0:1,false,false);
        when(reader.read(any(),eq(scope))).thenReturn(new Result(requested.metric(),requested,"student_exam_results",refs,values,applied,Instant.now(),true));
        var request=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),requested,"scores");
        if (mismatch.equals("valid")) assertThat(service.read(12L,request).values()).isEqualTo(values);
        else assertThatThrownBy(() -> service.read(12L,request)).isInstanceOf(BusinessException.class);
    }
    @ParameterizedTest @ValueSource(strings={"valid","recipients","unsubmitted"})
    void submissionRecipientsAndUnsubmittedRowsStayInsideTheOriginalFootprint(String mismatch) {
        var requested=new SemanticQuery.SubmissionStatistics(new SemanticQuery.Target("assignment",false),true);
        var refs=List.of(new Binding(new PendingSlot(0,Slot.ASSIGNMENT,0),new Resource(Kind.ASSIGNMENT,601,"assignment",List.of())));
        var prepared=prepared(requested,Material.ready("assignment_recipients",refs),SubmissionStats.class);
        var applied=new AccessScope(7,41,"OWNER",List.of(),mismatch.equals("recipients")?List.of(42L):List.of(42L,43L),true);
        var values=new SubmissionStats(2,1,50.0,List.of(new StudentRow(mismatch.equals("unsubmitted")?44L:43L,"fixture",true)));
        when(reader.read(any(),eq(scope))).thenReturn(new Result(requested.metric(),requested,"assignment_recipients",refs,values,applied,Instant.now(),true));
        var request=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),requested,"submission");
        if (mismatch.equals("valid")) assertThat(service.read(12L,request).values()).isEqualTo(values);
        else assertThatThrownBy(() -> service.read(12L,request)).isInstanceOf(BusinessException.class);
    }

    @ParameterizedTest @ValueSource(strings={"with_details","without_details","missing_disclosure_scope","wrong_value_type","foreign_slot","stored_class_scope"})
    void teacherStudentIdentityRequiresItsCanonicalDisclosureFootprint(String example) {
        var teacher=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(42L),true);
        var requested=new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget("student",false,example.equals("foreign_slot")?"class":null));
        var student=new Binding(new PendingSlot(0,Slot.STUDENT,0),new Resource(Kind.STUDENT,42,"student",List.of("class"),List.of(301L)));
        var refs=example.equals("foreign_slot")?List.of(student,new Binding(new PendingSlot(0,Slot.CLASS,0),new Resource(Kind.CLASS,301,"class",List.of()))):List.of(student);
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(turn.getConversation()));
        when(authorization.current(41L)).thenReturn(teacher);
        when(reader.supports(requested)).thenReturn(true);
        when(reader.valueType(requested)).thenAnswer(call -> Identified.class);
        when(reader.prepare(eq(requested),eq(0),eq(teacher),any())).thenReturn(Material.ready("student_identity",refs));
        when(reader.authorize(any(),eq(teacher))).thenReturn(true);
        if (example.equals("foreign_slot")) {
            assertThatThrownBy(() -> service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(requested))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(documents.load(turn)).isEmpty();assertThat(turn.getConversation().getContextJson()).isNull();
            assertThat(turn.getResponseJson()).isNull();verify(reader,never()).read(any(),any());return;
        }
        var prepared=service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(requested)));
        List<Binding> appliedRefs=refs;
        if (example.equals("stored_class_scope")) {
            // Simulate a corrupt persisted plan and an adapter that fails to reject it.
            var extra=new Binding(new PendingSlot(0,Slot.CLASS,0),new Resource(Kind.CLASS,302,"unrelated-class",List.of()));
            appliedRefs=new java.util.ArrayList<>(refs);appliedRefs.add(extra);
            var plan=(com.fasterxml.jackson.databind.node.ObjectNode)turn.getEvidenceJson().path("preparedState").path("plans").get(0);
            ((com.fasterxml.jackson.databind.node.ArrayNode)plan.path("resources")).add(mapper.valueToTree(extra));
        }
        var applied=new AccessScope(7,41,"INSTRUCTOR",example.equals("missing_disclosure_scope")?List.of():List.of(301L),List.of(42L),true);
        Values values=example.equals("wrong_value_type")?new Count(1):new Identified("student","STUDENT",example.equals("without_details")?List.of():List.of("class"));
        when(reader.read(any(),eq(teacher))).thenReturn(new Result(requested.metric(),requested,"student_identity",appliedRefs,values,applied,Instant.now(),true));
        var request=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),requested,"identity");
        if (example.equals("with_details") || example.equals("without_details")) {
            assertThat(service.read(12L,request).values()).isEqualTo(values);
            assertThat(service.canView(turn,41L)).isTrue();
        } else {
            assertThatThrownBy(() -> service.read(12L,request)).isInstanceOf(BusinessException.class);
            assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
            assertThat(turn.getResponseJson()).isNull();
        }
    }

    @Test void scoreHistoryWithoutAnExamFilterPreservesAllAuthorizedExamRows() {
        var requested=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("student",false,null),null,0);
        var refs=List.of(new Binding(new PendingSlot(0,Slot.STUDENT,0),new Resource(Kind.STUDENT,42,"student",List.of())));
        var prepared=prepared(requested,Material.ready("student_exam_results",refs),StudentScores.class);
        var applied=new AccessScope(7,41,"OWNER",List.of(),List.of(42L),true);
        var values=new StudentScores(42L,"student",List.of(new ScoreRow(501L,"first",80,2,true,"GRADED",null),
                new ScoreRow(502L,"second",100,1,true,"GRADED",null)),2,false,false);
        when(reader.read(any(),eq(scope))).thenReturn(new Result(requested.metric(),requested,"student_exam_results",refs,values,applied,Instant.now(),true));
        assertThat(service.read(12L,new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),requested,"all-exams")).values()).isEqualTo(values);
    }

    @Test void aClassUnionCannotReplaceItsCountWithAnotherValueVariant() {
        var requested=new SemanticQuery.DistinctStudents(List.of(new SemanticQuery.Target("class",false)));
        var refs=List.of(new Binding(new PendingSlot(0,Slot.CLASSES,0),new Resource(Kind.CLASS,301,"class",List.of())));
        var prepared=prepared(requested,Material.ready("class_union",refs),Count.class);
        when(reader.read(any(),eq(scope))).thenReturn(new Result(requested.metric(),requested,"class_union",refs,
                new Identified("untrusted","CLASS",List.of()),new AccessScope(7,41,"OWNER",List.of(301L),List.of(42L),true),Instant.now(),true));
        assertThatThrownBy(() -> service.read(12L,new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),requested,"wrong-variant")))
                .isInstanceOf(BusinessException.class);
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
    }
    @ParameterizedTest @ValueSource(ints={2,3})
    void classUnionCountCannotExceedTheDistinctAuthorizedSubjects(int count) {
        var requested=new SemanticQuery.DistinctStudents(List.of(new SemanticQuery.Target("a",false),new SemanticQuery.Target("b",false)));
        var refs=List.of(new Binding(new PendingSlot(0,Slot.CLASSES,0),new Resource(Kind.CLASS,301,"a",List.of())),new Binding(new PendingSlot(0,Slot.CLASSES,1),new Resource(Kind.CLASS,302,"b",List.of())));
        var prepared=prepared(requested,Material.ready("class_union",refs),Count.class);
        var applied=new AccessScope(7,41,"OWNER",List.of(301L,302L),List.of(1L,2L),true);
        when(reader.read(any(),eq(scope))).thenReturn(new Result(requested.metric(),requested,"class_union",refs,new Count(count),applied,Instant.now(),true));
        var request=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),requested,"union");
        if (count==2) assertThat(service.read(12L,request).values()).isEqualTo(new Count(2));
        else assertThatThrownBy(() -> service.read(12L,request)).isInstanceOf(BusinessException.class);
    }

    @Test void aClassResultCarriesItsOwnCohortRatherThanEveryPermissionTheActorHas() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        var refs=List.of(new Binding(new PendingSlot(0,Slot.CLASS,0),new Resource(Kind.CLASS,301,"A반",List.of())));
        var prepared=prepared(query,Material.ready("current_class_members",refs),Students.class);
        var applied=new AccessScope(7,41,"OWNER",List.of(301L),List.of(1L,2L),true);
        var values=new Students(List.of(new StudentRow(1L,"가",true),new StudentRow(2L,"나",true)),2,0,0,50,false,false);
        when(reader.read(any(),eq(scope))).thenReturn(new Result(query.metric(),query,"current_class_members",refs,values,applied,Instant.now(),true));
        var request=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),query,"class-read");
        assertThat(service.read(12L,request).values()).isEqualTo(values);
    }

    @Test void differentClassCohortIsRejectedEvenForAnAcademyOwner() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        var refs=List.of(new Binding(new PendingSlot(0,Slot.CLASS,0),new Resource(Kind.CLASS,301,"A반",List.of())));
        var prepared=prepared(query,Material.ready("current_class_members",refs),Students.class);
        var applied=new AccessScope(7,41,"OWNER",List.of(302L),List.of(1L),true);
        when(reader.read(any(),eq(scope))).thenReturn(new Result(query.metric(),query,"current_class_members",refs,
                new Students(List.of(new StudentRow(1L,"다른 반",true)),1,0,0,50,false,false),applied,Instant.now(),true));
        var request=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),query,"wrong-class");
        assertThatThrownBy(() -> service.read(12L,request)).isInstanceOf(BusinessException.class);
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
    }
    @Test void anExamAggregateUsesItsActualParticipantsAsItsAuthorizationFootprint() {
        var query=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("시험",false),List.of(),null);
        var refs=List.of(new Binding(new PendingSlot(0,Slot.EXAM,0),new Resource(Kind.EXAM,501,"시험",List.of())));
        var prepared=prepared(query,Material.ready("official_exam_results",refs),ExamStats.class);
        var applied=new AccessScope(7,41,"OWNER",List.of(),List.of(1L,2L,3L),true);
        var values=new ExamStats(3,80.0,List.of(new ScoreBand("official",3,100)));
        when(reader.read(any(),eq(scope))).thenReturn(new Result(query.metric(),query,"official_exam_results",refs,values,applied,Instant.now(),true));
        var request=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),query,"exam-read");
        assertThat(service.read(12L,request).values()).isEqualTo(values);
    }
    @Test void studentScorePayloadCannotClaimAnotherSubjectThanItsCanonicalPlan() {
        var query=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("학생",false,null),null,0);
        var refs=List.of(new Binding(new PendingSlot(0,Slot.STUDENT,0),new Resource(Kind.STUDENT,42,"학생",List.of())));
        var prepared=prepared(query,Material.ready("student_exam_results",refs),StudentScores.class);
        var applied=new AccessScope(7,41,"OWNER",List.of(),List.of(42L),true);
        var values=new StudentScores(43L,"다른 학생",List.of(),0,false,false);
        when(reader.read(any(),eq(scope))).thenReturn(new Result(query.metric(),query,"student_exam_results",refs,values,applied,Instant.now(),true));
        var request=new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),query,"wrong-subject");
        assertThatThrownBy(() -> service.read(12L,request)).isInstanceOf(BusinessException.class);
        assertThat(documents.load(turn).orElseThrow().evidence()).isEmpty();
    }

    @Test void partialCompletionNamesTheFailedApprovedMetricWithoutLosingVerifiedFacts() {
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(turn.getConversation()));
        when(authorization.current(41L)).thenReturn(scope);
        when(reader.supports(any())).thenReturn(true);
        when(reader.authorize(any(),eq(scope))).thenReturn(true);
        when(reader.valueType(query)).thenAnswer(call -> Count.class);
        when(reader.prepare(eq(query),eq(0),eq(scope),any())).thenReturn(Material.ready("active_students",List.of()));
        var submission=new SemanticQuery.SubmissionStatistics(new SemanticQuery.Target("과제",false),false);
        when(reader.prepare(eq(submission),eq(1),eq(scope),any())).thenReturn(Material.ready("assignment_recipients",List.of(new Binding(new PendingSlot(1,Slot.ASSIGNMENT,0),new Resource(Kind.ASSIGNMENT,601,"과제",List.of())))));
        var prepared=service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(query,submission)));
        when(reader.read(any(),eq(scope))).thenReturn(countResult(query.metric(),query,"active_students"));
        when(reader.render(any())).thenReturn("활성 학생 3명");
        var evidence=service.read(12L,readRequest(prepared));
        service.complete(new Complete(12L,1,token,"partial","completed",List.of(evidence.evidenceId()),Template.UNAVAILABLE,"untrusted worker answer"));
        assertThat(turn.getResponseJson().path("text").asText()).contains("활성 학생 3명","제출률","조회하지 못").doesNotContain("untrusted worker answer");
        verify(reader,times(1)).read(any(),any());
    }
}
