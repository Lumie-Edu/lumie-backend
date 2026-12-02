package com.lumie.ai.application.service;

import static com.lumie.ai.application.service.SemanticContextTransitions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.common.exception.BusinessException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class SemanticStateStoreTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final SemanticStateStore store = new SemanticStateStore(mapper);
    private final Instant now = Instant.parse("2026-11-26T00:00:00Z");

    private AcademyAssistantConversation conversation() {
        return new AcademyAssistantConversation(42L,"fixture-creation",now.plusSeconds(3600));
    }

    @Test void newConversationStartsWithoutTargetsOrWorkFromOtherConversations() {
        var loaded = store.load(conversation());
        assertThat(loaded.status()).isEqualTo(SemanticStateStore.LoadStatus.FRESH);
        assertThat(loaded.state().activeTask()).isEmpty();
        assertThat(loaded.state().selectedRefs()).isEmpty();
    }

    @Test void typedQueryAndConditionsSurviveTheActualJsonStorageShape() {
        var conversation = conversation();
        var query = new SemanticQuery.ExamStatistics(new SemanticQuery.Target("가상 시험",false),List.of(new SemanticQuery.Target("가상 A반",false)),new SemanticQuery.ScorePredicate("lt",80));
        var state = begin(store.load(conversation).state(),List.of(query));
        store.write(conversation,0,state);
        var loaded = store.load(conversation);
        assertThat(loaded.status()).isEqualTo(SemanticStateStore.LoadStatus.READY);
        assertThat(loaded.state().activeTask()).containsExactly(query);
        assertThat(loaded.state().contextVersion()).isEqualTo(conversation.getContextVersion());
    }

    @Test void oneDatabaseWriteRebasesTransientTransitionsAndCandidateVersionTogether() {
        var conversation = conversation();
        var slot = new PendingSlot(0,Slot.STUDENT,0);
        var state = begin(store.load(conversation).state(),List.of(new SemanticQuery.StudentScores(null,null,0)));
        state = waitForSelection(state,10,slot,List.of(new Choice("opaque-choice",new Resource(Kind.STUDENT,5,"가상 학생",List.of("가상 반")))),now.plusSeconds(60));
        var saved = store.write(conversation,0,state);
        assertThat(conversation.getContextVersion()).isEqualTo(1);
        assertThat(saved.contextVersion()).isEqualTo(1);
        assertThat(saved.candidateSet().contextVersion()).isEqualTo(1);
        var selected = choose(store.load(conversation).state(),10,1,"opaque-choice",now).orElseThrow();
        store.write(conversation,1,selected);
        assertThat(store.load(conversation).state().candidateSet()).isNull();
    }

    @Test void staleWriteDoesNotOverwriteAnyAggregateState() {
        var conversation = conversation();
        var state = begin(store.load(conversation).state(),List.of(new SemanticQuery.ActiveCount(true)));
        store.write(conversation,0,state);
        var before = conversation.getContextJson().deepCopy();
        assertThatThrownBy(() -> store.write(conversation,0,state)).isInstanceOf(BusinessException.class);
        assertThat(conversation.getContextJson()).isEqualTo(before);
        assertThat(conversation.getContextVersion()).isEqualTo(1);
    }

    @Test void unverifiedLegacyIdsRequireReconfirmationRatherThanBecomingAuthority() throws Exception {
        var conversation = conversation();
        conversation.updateContext(mapper.readTree("{\"selectedExamId\":9,\"selectedStudentId\":10,\"lastOperation\":\"exam_statistics\"}"));
        var loaded = store.load(conversation);
        assertThat(loaded.status()).isEqualTo(SemanticStateStore.LoadStatus.RECONFIRM);
        assertThat(loaded.state().selectedRefs()).isEmpty();
        assertThat(loaded.state().activeTask()).isEmpty();
        assertThat(conversation.getContextJson().path("selectedExamId").asInt()).isEqualTo(9);
    }

    @Test void corruptOrForeignVersionStateCannotRestoreReferences() throws Exception {
        var conversation = conversation();
        var state = begin(store.load(conversation).state(),List.of(new SemanticQuery.ActiveCount(true)));
        store.write(conversation,0,state);
        var json = conversation.getContextJson().deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode)json.path("semanticV2")).put("schemaVersion",99);
        conversation.updateContext(json);
        assertThat(store.load(conversation).status()).isEqualTo(SemanticStateStore.LoadStatus.RECONFIRM);
        assertThat(store.load(conversation).state().selectedRefs()).isEmpty();
    }

    @Test void unexpectedStoredFieldsAreRejectedEvenIfApplicationMapperIgnoresThem() {
        mapper.disable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        var permissiveBaseStore = new SemanticStateStore(mapper);
        var conversation = conversation();
        var state = begin(permissiveBaseStore.load(conversation).state(),List.of(new SemanticQuery.ActiveCount(true)));
        permissiveBaseStore.write(conversation,0,state);
        var json = conversation.getContextJson().deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode)json.path("semanticV2").path("activeTask").get(0)).put("tenantId",999);
        // Simulate corrupt persisted data without changing the aggregate version being tested.
        ((com.fasterxml.jackson.databind.node.ObjectNode)conversation.getContextJson()).set("semanticV2",json.path("semanticV2"));
        assertThat(permissiveBaseStore.load(conversation).status()).isEqualTo(SemanticStateStore.LoadStatus.RECONFIRM);
    }

    @Test void missingReferenceProvenanceRequiresReconfirmationAndNeverImportsSuccessfulHistory() {
        var conversation=conversation();
        var state=begin(store.load(conversation).state(),List.of(new SemanticQuery.ActiveCount(true)));
        store.write(conversation,0,state);
        ((com.fasterxml.jackson.databind.node.ObjectNode)conversation.getContextJson().path("semanticV2")).remove("referenceTask");
        assertThat(store.load(conversation).status()).isEqualTo(SemanticStateStore.LoadStatus.RECONFIRM);
        assertThat(store.load(conversation).state().referenceTask().bindings()).isEmpty();
    }
    @Test void aReferenceWithoutItsSourceTaskCannotRestoreAnyCanonicalAuthority() {
        var conversation=conversation();var state=begin(store.load(conversation).state(),List.of(new SemanticQuery.ActiveCount(true)));
        store.write(conversation,0,state);
        var binding=new Binding(new PendingSlot(0,Slot.CLASS,0),new Resource(Kind.CLASS,301,"class",List.of()));
        com.fasterxml.jackson.databind.node.ObjectNode reference=mapper.valueToTree(new ReferenceTask(java.util.UUID.randomUUID(),List.of(binding)));
        reference.putNull("taskId");
        ((com.fasterxml.jackson.databind.node.ObjectNode)conversation.getContextJson().path("semanticV2")).set("referenceTask",reference);
        var loaded=store.load(conversation);
        assertThat(loaded.status()).isEqualTo(SemanticStateStore.LoadStatus.RECONFIRM);
        assertThat(loaded.state().referenceTask().bindings()).isEmpty();assertThat(loaded.state().selectedRefs()).isEmpty();
    }
    @Test void referenceProvenanceSurvivesPersistenceAndVersionRebasing() {
        var conversation=conversation();
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        var state=begin(store.load(conversation).state(),List.of(query));
        var slot=new PendingSlot(0,Slot.CLASS,0);
        var resource=new Resource(Kind.CLASS,301,"A반",List.of());
        state=waitForSelection(state,7,slot,List.of(new Choice("selected",resource)),now.plusSeconds(60));
        state=choose(state,7,state.contextVersion(),"selected",now).orElseThrow();
        var sourceTask=state.taskId();
        store.write(conversation,0,begin(state,List.of(new SemanticQuery.ClassMembers(new SemanticQuery.Target(null,true),0))));
        var loaded=store.load(conversation);
        assertThat(loaded.status()).isEqualTo(SemanticStateStore.LoadStatus.READY);
        assertThat(loaded.state().referenceTask().taskId()).isEqualTo(sourceTask);
        assertThat(loaded.state().referenceTask().bindings()).containsExactly(new Binding(slot,resource));
    }

    @Test void missingOriginalScopeRequiresReconfirmationInsteadOfAssumingCurrentAcademy() {
        var conversation=conversation();
        store.write(conversation,0,begin(store.load(conversation).state(),List.of(new SemanticQuery.ClassMembers(null,0))));
        ((com.fasterxml.jackson.databind.node.ObjectNode)conversation.getContextJson().path("semanticV2")).remove("scopeMention");
        assertThat(store.load(conversation).status()).isEqualTo(SemanticStateStore.LoadStatus.RECONFIRM);
        assertThat(store.load(conversation).state().activeTask()).isEmpty();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"id_zero","id_negative","kind_null","label_null","class_zero","class_duplicate"})
    void corruptCanonicalResourceCannotRestoreConfirmedAuthority(String corruption) {
        var conversation=conversation();var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        var slot=new PendingSlot(0,Slot.CLASS,0);
        var initial=begin(store.load(conversation).state(),List.of(query));
        var plan=new ResolvedPlan(java.util.UUID.randomUUID(),0,query,List.of(new Binding(slot,new Resource(Kind.CLASS,301,"A반",List.of()))),
                "current_class_members",new AuthorizationStamp(7,42,"OWNER",List.of()));
        store.write(conversation,0,resolved(initial,List.of(plan)));
        var resource=(com.fasterxml.jackson.databind.node.ObjectNode)conversation.getContextJson().path("semanticV2").path("selectedRefs").get(0).path("resource");
        switch(corruption) {
            case "id_zero" -> resource.put("id",0);case "id_negative" -> resource.put("id",-1);
            case "kind_null" -> resource.putNull("kind");case "label_null" -> resource.putNull("label");
            case "class_zero" -> resource.putArray("disclosedClassIds").add(0);
            case "class_duplicate" -> resource.putArray("disclosedClassIds").add(301).add(301);
            default -> throw new IllegalArgumentException("Unknown corruption");
        }
        var loaded=store.load(conversation);
        assertThat(loaded.status()).isEqualTo(SemanticStateStore.LoadStatus.RECONFIRM);
        assertThat(loaded.state().selectedRefs()).isEmpty();assertThat(loaded.state().plans()).isEmpty();
    }

    private record RootCase(String json,SemanticStateStore.LoadStatus status) {}
    static java.util.stream.Stream<RootCase> roots() {
        return java.util.stream.Stream.of(new RootCase("null",SemanticStateStore.LoadStatus.FRESH),new RootCase("{}",SemanticStateStore.LoadStatus.FRESH),
            new RootCase("[]",SemanticStateStore.LoadStatus.RECONFIRM),new RootCase("\"legacy\"",SemanticStateStore.LoadStatus.RECONFIRM),
            new RootCase("17",SemanticStateStore.LoadStatus.RECONFIRM),new RootCase("true",SemanticStateStore.LoadStatus.RECONFIRM),
            new RootCase("{\"semanticV2\":[]}",SemanticStateStore.LoadStatus.RECONFIRM),new RootCase("{\"semanticV2\":null}",SemanticStateStore.LoadStatus.RECONFIRM));
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("roots")
    void absentOrNonStateJsonNeverBecomesTargetAuthority(RootCase example) throws Exception {
        var conversation=conversation();conversation.updateContext(mapper.readTree(example.json()));
        var loaded=store.load(conversation);assertThat(loaded.status()).isEqualTo(example.status());
        assertThat(loaded.state().activeTask()).isEmpty();assertThat(loaded.state().selectedRefs()).isEmpty();
        assertThat(loaded.state().contextVersion()).isEqualTo(conversation.getContextVersion());
    }
    @Test void validSchemaWithWrongAggregateVersionStillRequiresReconfirmation() {
        var conversation=conversation();store.write(conversation,0,begin(store.load(conversation).state(),List.of(new SemanticQuery.ActiveCount(true))));
        ((com.fasterxml.jackson.databind.node.ObjectNode)conversation.getContextJson().path("semanticV2")).put("contextVersion",99);
        assertThat(store.load(conversation).status()).isEqualTo(SemanticStateStore.LoadStatus.RECONFIRM);
    }
    @Test void writingOneFeatureStatePreservesOtherRootFieldsWithoutImportingTheirAuthority() throws Exception {
        var conversation=conversation();conversation.updateContext(mapper.readTree("{\"anotherFeature\":{\"label\":\"keep\"}}"));
        var loaded=store.load(conversation);assertThat(loaded.status()).isEqualTo(SemanticStateStore.LoadStatus.RECONFIRM);
        store.write(conversation,conversation.getContextVersion(),begin(loaded.state(),List.of(new SemanticQuery.ActiveCount(true))));
        assertThat(conversation.getContextJson().path("anotherFeature").path("label").asText()).isEqualTo("keep");
        assertThat(store.load(conversation).status()).isEqualTo(SemanticStateStore.LoadStatus.READY);
    }
    @Test void anExplicitNewStateReplacesAnUnstructuredRootAtTheExpectedVersion() throws Exception {
        var conversation=conversation();conversation.updateContext(mapper.readTree("[]"));
        var state=begin(store.load(conversation).state(),List.of(new SemanticQuery.ActiveCount(true)));
        store.write(conversation,conversation.getContextVersion(),state);
        assertThat(conversation.getContextJson().isObject()).isTrue();assertThat(store.load(conversation).status()).isEqualTo(SemanticStateStore.LoadStatus.READY);
    }
    @Test void oldResourceJsonDoesNotInventClassDisclosureIds() throws Exception {
        var resource=mapper.readValue("{\"kind\":\"STUDENT\",\"id\":111,\"label\":\"student\",\"disambiguators\":[\"A반\"]}",Resource.class);
        assertThat(resource.disclosedClassIds()).isEmpty();assertThat(resource.disambiguators()).containsExactly("A반");
    }

}
