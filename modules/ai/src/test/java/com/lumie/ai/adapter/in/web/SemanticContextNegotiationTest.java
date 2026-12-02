package com.lumie.ai.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.MapperFeature;
import com.lumie.ai.adapter.out.config.SemanticWebConfiguration;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.HttpMessageConverter;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.service.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class SemanticContextNegotiationTest {
    private static final String HEADER="X-Chatbot-Context-Version";
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticExecutionService execution=mock(SemanticExecutionService.class);
    private final SemanticClaimService claims=mock(SemanticClaimService.class);
    private MockMvc mvc;
    @BeforeEach void initialize() {
        var context=new ModelContext(2,4,Phase.IDLE,Scope.UNSPECIFIED,List.of(),List.of(),List.of(),List.of(),false,false);
        when(claims.claim(eq(12L),any())).thenReturn(new ClaimView("claimed","token","message",context,TaskReadDisposition.AVAILABLE));
        when(execution.selectCandidate(eq(12L),any())).thenReturn(context);
        configureMvc(false);
    }
    private void configureMvc(boolean defaultViewInclusion) {
        mapper.configure(MapperFeature.DEFAULT_VIEW_INCLUSION,defaultViewInclusion);
        var converter=new MappingJackson2HttpMessageConverter(mapper);
        List<HttpMessageConverter<?>> converters=new java.util.ArrayList<>();converters.add(converter);
        new SemanticWebConfiguration().extendMessageConverters(converters);
        mvc=MockMvcBuilders.standaloneSetup(new SemanticChatbotController(execution, claims, mock(IdentityHintsService.class),
                new ChatbotOperationTelemetry(new SimpleMeterRegistry())))
                .setMessageConverters(converter).build();
    }
    @ParameterizedTest @CsvSource({"claim,default","claim,2","selection,default","selection,2"})
    void oldContextHasExactlyTheExistingFields(String operation,String version) throws Exception {
        var context=call(operation,version);
        var keys=new java.util.HashSet<String>();context.fieldNames().forEachRemaining(keys::add);
        assertThat(keys).isEqualTo(Set.of("semanticVersion","contextVersion","phase","scopeMention","activeTask","selectedTargets","pendingSlots","choices","selectionApplied","reconfirm"));
        assertThat(context.path("semanticVersion").asInt()).isEqualTo(2);
    }
    @ParameterizedTest @CsvSource({"claim,3","selection,3"})
    void optedInContextHasExplicitNullableChoiceSlotWithoutChangingSemanticVersion(String operation,String version) throws Exception {
        var context=call(operation,version);
        assertThat(context.has("choiceSlot")).isTrue();
        assertThat(context.path("choiceSlot").isNull()).isTrue();
        assertThat(context.path("semanticVersion").asInt()).isEqualTo(2);
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void viewsPreserveNestedQueriesAndOmitAnInternallyPresentSlotOnlyForV2(boolean defaults) throws Exception {
        configureMvc(defaults);
        var slot=new PendingSlot(0,Slot.CLASS,0);
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("Class name",false),0);
        var context=new ModelContext(2,4,Phase.WAITING_FOR_SELECTION,Scope.UNSPECIFIED,List.of(query),List.of(),List.of(slot),List.of(new ChoiceView("opaque","Class name",List.of())),false,false,slot);
        when(claims.claim(eq(12L),any())).thenReturn(new ClaimView("claimed","token","message",context,TaskReadDisposition.AVAILABLE));
        when(execution.selectCandidate(eq(12L),any())).thenReturn(context);
        for (String operation:List.of("claim","selection")) {
            for (String version:List.of("default","2","3")) {
                var value=call(operation,version);
                assertThat(value.path("activeTask").size()).isEqualTo(1);
                assertThat(value.path("activeTask").get(0).path("metric").asText()).isEqualTo("classes.members");
                assertThat(value.path("activeTask").get(0).path("classTarget")).isEqualTo(mapper.valueToTree(query.classTarget()));
                assertThat(value.path("activeTask").get(0).path("page").asInt()).isZero();
                assertThat(value.path("pendingSlots")).isEqualTo(mapper.valueToTree(List.of(slot)));
                assertThat(value.path("choices")).isEqualTo(mapper.valueToTree(context.choices()));
                if (version.equals("3")) assertThat(value.path("choiceSlot")).isEqualTo(mapper.valueToTree(slot));
                else assertThat(value.has("choiceSlot")).isFalse();
            }
        }
        assertThat(mapper.isEnabled(MapperFeature.DEFAULT_VIEW_INCLUSION)).isEqualTo(defaults);
        assertThat(mapper.valueToTree(new Unrelated(null)).has("nullable")).isTrue();
    }
    private record Unrelated(String nullable) {}

    @ParameterizedTest @CsvSource({"claim,1","claim,4","claim,abc","selection,1","selection,4","selection,abc"})
    void invalidProjectionVersionIsRejectedBeforeAnyServiceOrStateCall(String operation,String version) throws Exception {
        clearInvocations(execution,claims);
        var body=operation.equals("claim")?"{\"eventId\":\"00000000-0000-0000-0000-000000000001\",\"generation\":1}":"{\"generation\":1,\"attemptToken\":\"token\",\"contextVersion\":4,\"handle\":\"opaque\"}";
        var response=mvc.perform(post("/internal/chatbot/v2/turns/12/"+operation).header(HEADER,version).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(400);
        verifyNoInteractions(execution,claims);
    }
    @Test void unclaimedResponseStillContainsItsNullableFields() throws Exception {
        when(claims.claim(eq(12L),any())).thenReturn(new ClaimView("completed",null,null,null,null));
        assertThat(call("claim","3").isNull()).isTrue();
    }

    private JsonNode call(String operation,String version) throws Exception {
        var body=operation.equals("claim")?"{\"eventId\":\"00000000-0000-0000-0000-000000000001\",\"generation\":1}":"{\"generation\":1,\"attemptToken\":\"token\",\"contextVersion\":4,\"handle\":\"opaque\"}";
        var request=post("/internal/chatbot/v2/turns/12/"+operation).contentType(MediaType.APPLICATION_JSON).content(body);
        if (!version.equals("default")) request.header(HEADER,version);
        var response=mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        var value=mapper.readTree(response.getContentAsString());
        return operation.equals("claim")?value.path("context"):value;
    }
}
