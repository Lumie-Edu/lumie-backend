package com.lumie.ai.application.service;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.lumie.ai.application.dto.SemanticSelectionReceipt;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SemanticStorageJsonTest {

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "new_wire_metric")
    @JsonSubTypes(@JsonSubTypes.Type(value = SemanticQuery.ActiveList.class, name = "new_wire_name"))
    private interface FutureApiQuery {}

    @Test
    void databaseFieldsAndDiscriminatorsDoNotFollowHttpMapperChanges() {
        var query = new SemanticQuery.ActiveList(true, 0);
        var state = SemanticContextTransitions.begin(SemanticConversationState.empty(0), List.of(query), Scope.CURRENT);
        var api = new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .addMixIn(SemanticQuery.class, FutureApiQuery.class);
        var apiState = api.valueToTree(state);
        var stored = SemanticStorageJson.encode(state);

        assertThat(apiState.path("active_task").get(0).path("new_wire_metric").asText()).isEqualTo("new_wire_name");
        assertThat(stored.path("activeTask").get(0).path("metric").asText()).isEqualTo("students.active_list");
        assertThat(stored.path("activeTask").get(0).path("activeOnly").asBoolean()).isTrue();
        assertThat(stored.path("scopeMention").asText()).isEqualTo("current");
        assertThat(SemanticStorageJson.decode(stored, SemanticConversationState.class)).isEqualTo(state);
    }

    @Test
    void decodesLegacySelectionReceiptWithItsQueryAndCanonicalTarget() throws Exception {
        var old = new ObjectMapper().readTree("""
                {"schemaVersion":1,"taskId":"08c96032-48db-4dc2-91c5-02c094ebf636",
                 "candidateSetId":"a9194533-bd36-4b31-a650-371459311708","sourceContextVersion":4,
                 "appliedContextVersion":5,"handle":"previous-choice",
                 "query":{"metric":"exams.find","exam":{"name":"시험","fromContext":false}},
                 "binding":{"slot":{"taskIndex":0,"slot":"EXAM","ordinal":0},
                 "resource":{"kind":"EXAM","id":71,"label":"시험","disambiguators":[],"disclosedClassIds":[]}}}
                """);
        var receipt = SemanticStorageJson.decode(old, SemanticSelectionReceipt.class);
        assertThat(receipt.binding().resource().id()).isEqualTo(71);
        assertThat(new ObjectMapper().readTree(SemanticStorageJson.encode(receipt).toString())).isEqualTo(old);
    }

    @Test
    void rejectsAnIncompleteStoredTarget() throws Exception {
        var incomplete = new ObjectMapper().readTree(
                "{\"metric\":\"exams.find\",\"exam\":{\"name\":\"시험\"}}");
        assertThatThrownBy(() -> SemanticStorageJson.decode(incomplete, SemanticQuery.class))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
