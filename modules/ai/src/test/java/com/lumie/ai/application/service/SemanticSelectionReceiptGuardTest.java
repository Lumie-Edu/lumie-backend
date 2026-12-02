package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Selection;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.common.exception.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/** Independent persistence-boundary checks: malformed state must not acquire model authority. */
class SemanticSelectionReceiptGuardTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticStateStore states=new SemanticStateStore(mapper);
    private final SemanticTurnPersistencePort persistence=mock(SemanticTurnPersistencePort.class);
    private final SemanticAuthorizationService policy=mock(SemanticAuthorizationService.class);
    private final SemanticDomainReader reader=mock(SemanticDomainReader.class);
    private final SemanticExecutionService service=new SemanticExecutionService(persistence,states,
            new SemanticEvidenceStore(mapper),policy,List.of(reader),mapper);
    private final SemanticQuery query=new SemanticQuery.StudentScores(
            new SemanticQuery.StudentTarget("서지안",false,null),null,0);
    private final PendingSlot slot=new PendingSlot(0,Slot.STUDENT,0);
    private final Resource student=new Resource(Kind.STUDENT,221,"서지안",List.of("은하반"));
    private final AccessScope scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private AcademyAssistantConversation conversation;
    private AcademyAssistantTurn turn;
    private String token;

    @BeforeEach void initialize() {
        conversation=new AcademyAssistantConversation(41L,"independent-selection",Instant.now().plusSeconds(3600));
        ReflectionTestUtils.setField(conversation,"id",3L);
        var pending=SemanticContextTransitions.begin(states.load(conversation).state(),List.of(query));
        pending=SemanticContextTransitions.waitForSelection(pending,3,slot,
                List.of(new Choice("offered-a",student),new Choice("offered-b",
                        new Resource(Kind.STUDENT,222,"서지안",List.of("바다반")))),Instant.now().plusSeconds(120));
        states.write(conversation,0,pending);
        turn=new AcademyAssistantTurn(conversation,41L,"key","fingerprint","은하반 학생",null,
                Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(turn,"id",12L);
        token=turn.claim(Instant.now(),Instant.now().plusSeconds(60));
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(policy.current(41L)).thenReturn(scope);
        when(reader.supports(any())).thenReturn(true);
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(true);
        when(reader.projectModelTarget(any(),any(),eq(scope))).thenReturn(
                Optional.of(new TargetHint(0,Slot.STUDENT,0,"서지안",List.of("은하반"))));
    }

    private ModelContext select(long version,String handle) {
        return service.selectCandidate(12L,new Selection(turn.getGeneration(),token,version,handle));
    }

    private ObjectNode storedState() {
        return (ObjectNode)conversation.getContextJson().path("semanticV2");
    }

    private void assertRejectedWithoutMutation(long version,String handle) {
        JsonNode before=conversation.getContextJson().deepCopy();
        JsonNode receipt=turn.getSelectionReceiptJson();
        long contextVersion=conversation.getContextVersion();
        clearInvocations(reader);
        assertThatThrownBy(() -> select(version,handle)).isInstanceOf(BusinessException.class);
        assertThat(conversation.getContextJson()).isEqualTo(before);
        assertThat(conversation.getContextVersion()).isEqualTo(contextVersion);
        assertThat(turn.getSelectionReceiptJson()).isEqualTo(receipt);
        verify(reader,never()).read(any(),any());
        verify(reader,never()).projectModelTarget(any(),any(),any());
    }

    @ParameterizedTest @ValueSource(strings={"other_offered_handle","outside_versions"})
    void receiptReplayCannotRebindAnOfferedIdentityOrAcceptAnUnrelatedVersion(String invalid) {
        long source=conversation.getContextVersion();
        assertThat(select(source,"offered-a").selectionApplied()).isTrue();
        assertRejectedWithoutMutation(invalid.equals("outside_versions")?source+10:source,
                invalid.equals("other_offered_handle")?"offered-b":"offered-a");
        assertThat(states.load(conversation).state().selectedRefs()).containsExactly(new Binding(slot,student));
    }

    @ParameterizedTest @ValueSource(strings={"task","query","negative_index","outside_index","binding_slot","binding_kind"})
    void persistedReceiptCannotOutliveItsExactTaskQueryAndCanonicalBinding(String invalid) {
        long source=conversation.getContextVersion();
        select(source,"offered-a");
        var receipt=(ObjectNode)turn.getSelectionReceiptJson();
        var binding=(ObjectNode)receipt.path("binding");
        switch (invalid) {
            case "task" -> receipt.put("taskId",java.util.UUID.randomUUID().toString());
            case "query" -> receipt.set("query",mapper.valueToTree(new SemanticQuery.StudentScores(
                    new SemanticQuery.StudentTarget("다른 학생",false,null),null,0)));
            case "negative_index" -> ((ObjectNode)binding.path("slot")).put("taskIndex",-1);
            case "outside_index" -> ((ObjectNode)binding.path("slot")).put("taskIndex",1);
            case "binding_slot" -> ((ObjectNode)binding.path("slot")).set("slot",mapper.valueToTree(Slot.EXAM));
            case "binding_kind" -> binding.set("resource",mapper.valueToTree(
                    new Resource(Kind.EXAM,221,"같은 숫자",List.of())));
            default -> throw new IllegalArgumentException(invalid);
        }
        // Simulate persisted checkpoint drift, not a public API capability to replace a receipt.
        ReflectionTestUtils.setField(turn,"selectionReceiptJson",receipt);
        assertRejectedWithoutMutation(source,"offered-a");
        verify(reader,never()).authorizeTarget(any(),any(),any());
    }

    @Test void receiptIsImmutableButIdenticalRecordingIsIdempotent() {
        select(conversation.getContextVersion(),"offered-a");
        JsonNode original=turn.getSelectionReceiptJson();
        turn.recordSelectionReceipt(original.deepCopy());
        assertThat(turn.getSelectionReceiptJson()).isEqualTo(original);
        var replacement=(ObjectNode)original.deepCopy();replacement.put("handle","offered-b");
        assertThatThrownBy(() -> turn.recordSelectionReceipt(replacement)).isInstanceOf(IllegalArgumentException.class);
        assertThat(turn.getSelectionReceiptJson()).isEqualTo(original);
        ((ObjectNode)turn.getSelectionReceiptJson()).put("handle","outside-mutation");
        assertThat(turn.getSelectionReceiptJson()).isEqualTo(original);
        verify(reader,never()).read(any(),any());
    }

    @ParameterizedTest @ValueSource(strings={"duplicate_handle","blank_handle","long_handle","missing_slot",
            "missing_slot_kind","missing_resource","wrong_resource_kind","outside_task","exam_group_ordinal","class_group_ordinal",
            "selected_missing_slot","selected_wrong_kind"})
    void invalidButDecodablePersistedProjectionReconfirmsWithoutDomainReads(String invalid) {
        var baseline=service.claimProjection(12L,turn.getGeneration(),token);
        assertThat(baseline.taskReadDisposition()).isEqualTo(TaskReadDisposition.AVAILABLE);
        assertThat(baseline.context().choices()).hasSize(2);
        var candidate=(ObjectNode)storedState().path("candidateSet");
        var first=(ObjectNode)candidate.path("choices").get(0);
        var candidateSlot=(ObjectNode)candidate.path("slot");
        switch (invalid) {
            case "duplicate_handle" -> ((ObjectNode)candidate.path("choices").get(1)).put("handle","offered-a");
            case "blank_handle" -> first.put("handle"," ");
            case "long_handle" -> first.put("handle","x".repeat(129));
            case "missing_slot" -> candidate.putNull("slot");
            case "missing_slot_kind" -> candidateSlot.putNull("slot");
            case "missing_resource" -> first.putNull("resource");
            case "wrong_resource_kind" -> first.set("resource",mapper.valueToTree(new Resource(Kind.EXAM,221,"시험",List.of())));
            case "outside_task" -> candidateSlot.put("taskIndex",1);
            case "selected_missing_slot", "selected_wrong_kind" -> {
                storedState().putNull("candidateSet");
                var selected=mapper.createObjectNode();
                selected.set("slot",invalid.equals("selected_missing_slot")?mapper.nullNode():mapper.valueToTree(slot));
                selected.set("resource",mapper.valueToTree(invalid.equals("selected_wrong_kind")
                        ?new Resource(Kind.EXAM,221,"시험",List.of()):student));
                storedState().set("selectedRefs",mapper.createArrayNode().add(selected));
            }
            case "exam_group_ordinal", "class_group_ordinal" -> {
                var target=new SemanticQuery.Target("은하반",false);
                SemanticQuery grouped=invalid.equals("exam_group_ordinal")
                        ?new SemanticQuery.ExamStatistics(new SemanticQuery.Target("진단",false),List.of(target),null)
                        :new SemanticQuery.DistinctStudents(List.of(target));
                // Serialize each polymorphic query as a root value: an erased List root loses its metric type ID.
                storedState().set("activeTask",mapper.createArrayNode().add(mapper.valueToTree(grouped)));
                candidate.set("slot",mapper.valueToTree(new PendingSlot(0,
                        invalid.equals("exam_group_ordinal")?Slot.CLASS_SCOPE:Slot.CLASSES,0)));
                for (var choice:candidate.path("choices")) ((ObjectNode)choice).set("resource",
                        mapper.valueToTree(new Resource(Kind.CLASS,301,"은하반",List.of())));
                assertThat(states.load(conversation).status()).isEqualTo(SemanticStateStore.LoadStatus.READY);
                var validGroup=service.claimProjection(12L,turn.getGeneration(),token);
                assertThat(validGroup.taskReadDisposition()).isEqualTo(TaskReadDisposition.AVAILABLE);
                assertThat(validGroup.context().choices()).hasSize(2);
                assertThat(validGroup.context().choiceSlot().ordinal()).isZero();
                ((ObjectNode)candidate.path("slot")).put("ordinal",1);
            }
            default -> throw new IllegalArgumentException(invalid);
        }
        assertThat(states.load(conversation).status()).isEqualTo(SemanticStateStore.LoadStatus.READY);
        JsonNode before=conversation.getContextJson().deepCopy();
        clearInvocations(reader);
        var result=service.claimProjection(12L,turn.getGeneration(),token);
        assertThat(result.taskReadDisposition()).isEqualTo(TaskReadDisposition.RECONFIRM);
        assertThat(result.context().reconfirm()).isTrue();
        assertThat(result.context().choices()).isEmpty();
        assertThat(result.context().selectedTargets()).isEmpty();
        assertThat(result.context().activeTask()).isEmpty();
        assertThat(result.context().choiceSlot()).isNull();
        assertThat(conversation.getContextJson()).isEqualTo(before);
        assertThat(turn.getSelectionReceiptJson()).isNull();
        verifyNoInteractions(reader);
    }

    @ParameterizedTest @ValueSource(strings={"empty","oversized","null_handle"})
    void persistedCandidateCardinalityAndNullHandlesCannotAcquireProjectionAuthority(String invalid) {
        var baseline=service.claimProjection(12L,turn.getGeneration(),token);
        assertThat(baseline.taskReadDisposition()).isEqualTo(TaskReadDisposition.AVAILABLE);
        assertThat(baseline.context().choices()).hasSize(2);
        var candidate=(ObjectNode)storedState().path("candidateSet");
        var choices=(com.fasterxml.jackson.databind.node.ArrayNode)candidate.path("choices");
        var original=(ObjectNode)choices.get(0).deepCopy();
        switch (invalid) {
            case "empty" -> choices.removeAll();
            case "oversized" -> {
                choices.removeAll();
                for (int index=0;index<21;index++) {
                    var choice=original.deepCopy();choice.put("handle","distinct-offer-"+index);
                    choices.add(choice);
                }
            }
            case "null_handle" -> ((ObjectNode)choices.get(0)).putNull("handle");
            default -> throw new IllegalArgumentException(invalid);
        }
        assertThat(states.load(conversation).status()).isEqualTo(SemanticStateStore.LoadStatus.READY);
        var before=conversation.getContextJson().deepCopy();
        long version=conversation.getContextVersion();
        clearInvocations(reader);
        var result=service.claimProjection(12L,turn.getGeneration(),token);
        assertThat(result.taskReadDisposition()).isEqualTo(TaskReadDisposition.RECONFIRM);
        assertThat(result.context().reconfirm()).isTrue();
        assertThat(result.context().choices()).isEmpty();
        assertThat(result.context().selectedTargets()).isEmpty();
        assertThat(result.context().activeTask()).isEmpty();
        assertThat(result.context().choiceSlot()).isNull();
        assertThat(conversation.getContextJson()).isEqualTo(before);
        assertThat(conversation.getContextVersion()).isEqualTo(version);
        assertThat(turn.getSelectionReceiptJson()).isNull();
        verifyNoInteractions(reader);
    }

    @Test void currentVersionReceiptReplayReauthorizesWithoutApplyingSelectionTwice() {
        long source=conversation.getContextVersion();
        var first=select(source,"offered-a");
        long current=conversation.getContextVersion();
        assertThat(current).isEqualTo(source+1);
        var before=conversation.getContextJson().deepCopy();
        var receipt=turn.getSelectionReceiptJson();
        clearInvocations(reader);
        var replay=select(current,"offered-a");
        assertThat(replay).isEqualTo(first);
        assertThat(replay.selectionApplied()).isTrue();
        assertThat(replay.contextVersion()).isEqualTo(current);
        assertThat(conversation.getContextJson()).isEqualTo(before);
        assertThat(conversation.getContextVersion()).isEqualTo(current);
        assertThat(turn.getSelectionReceiptJson()).isEqualTo(receipt);
        verify(reader,atLeastOnce()).authorizeTarget(eq(query),eq(new Binding(slot,student)),eq(scope));
        verify(reader,atLeastOnce()).projectModelTarget(eq(query),eq(new Binding(slot,student)),eq(scope));
        verify(reader,never()).read(any(),any());
    }

    @ParameterizedTest @ValueSource(strings={"prepared_document","legacy_selection"})
    void firstSelectionCannotOverwriteAnAlreadyEstablishedAttemptOrLegacyChoice(String established) throws Exception {
        long version=conversation.getContextVersion();
        assertThat(service.claimProjection(12L,turn.getGeneration(),token).taskReadDisposition())
                .isEqualTo(TaskReadDisposition.AVAILABLE);
        if (established.equals("prepared_document")) {
            var state=states.load(conversation).state();
            String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            var document=new Document(2,turn.getGeneration(),digest,state.taskId(),version,
                    "prepared-selection-guard",List.of(),List.of(),null,null,List.of());
            var documents=new SemanticEvidenceStore(mapper);
            documents.write(turn,document);
            assertThat(documents.load(turn)).contains(document);
        } else {
            ReflectionTestUtils.setField(turn,"selectionHandle","offered-b");
            assertThat(turn.getSelectionReceiptJson()).isNull();
            assertThat(service.claimProjection(12L,turn.getGeneration(),token).taskReadDisposition())
                    .isEqualTo(TaskReadDisposition.RECONFIRM);
        }
        var evidence=turn.getEvidenceJson()==null?null:turn.getEvidenceJson().deepCopy();
        var legacyHandle=turn.getSelectionHandle();
        assertRejectedWithoutMutation(version,"offered-a");
        assertThat(turn.getEvidenceJson()).isEqualTo(evidence);
        assertThat(turn.getSelectionHandle()).isEqualTo(legacyHandle);
        verifyNoInteractions(reader);
    }
}
