package com.lumie.app.assistant.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.auth.adapter.out.config.SessionConfig;
import com.lumie.auth.application.dto.request.LoginRequest;
import com.lumie.auth.application.service.AuthSessionService;
import com.lumie.auth.domain.vo.DeviceCategory;
import com.lumie.auth.domain.vo.SessionMetadata;
import com.lumie.common.tenant.TenantContextHolder;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/** Exercise the actual scoped Jackson converter before any missing-turn lookup can run. */
@Tag("integration")
class SemanticHttpContractTest extends SemanticApiTestBase {
    private final MockMvc mvc;
    private final ObjectMapper mapper;
    private final AuthSessionService auth;
    private final SessionConfig sessions;
    @Autowired SemanticHttpContractTest(MockMvc mvc,ObjectMapper mapper,AuthSessionService auth,SessionConfig sessions) {
        this.mvc=mvc;this.mapper=mapper;this.auth=auth;this.sessions=sessions;
    }

    @ParameterizedTest
    @ValueSource(strings={
        "{\"metric\":\"students.active_count\",\"activeOnly\":true,\"registeredOnly\":true}",
        "{\"metric\":\"students.active_count\",\"activeOnly\":\"true\"}",
        "{\"metric\":\"students.active_list\",\"page\":1.5}",
        "{\"metric\":\"billing.remaining_student_quota\"}",
        "{\"metric\":\"exams.find\",\"exam\":{\"name\":\"가상 시험\",\"fromContext\":false,\"id\":8}}",
        "{\"metric\":\"exams.statistics\",\"exam\":{\"name\":\"가상 시험\",\"fromContext\":false},\"scorePredicate\":{\"operator\":\"lte\",\"value\":80}}"
    })
    void unsupportedFieldsAndScalarCoercionAreRejectedAtTheHttpBoundary(String query) throws Exception {
        String body="{\"generation\":1,\"attemptToken\":\"fixture-token\",\"contextVersion\":0,\"mode\":\"new\",\"scope\":\"current\",\"queries\":["+query+"]}";
        var result=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/v2/turns/999999/prepare","semantic-a",body)).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @ParameterizedTest @ValueSource(strings={"unknown_mode","null_mode","missing_mode","numeric_mode","unknown_scope",
            "null_queries","missing_queries","empty_queries","too_many_queries","zero_generation","negative_context"})
    void invalidPreparationEnvelopesAreRejectedBeforeAnyTurnLookup(String invalid) throws Exception {
        var body=mapper.createObjectNode().put("generation",1).put("attemptToken","fixture-token").put("contextVersion",0)
                .put("mode","new").put("scope","current");
        var query=mapper.createObjectNode().put("metric","students.active_count").put("activeOnly",true);
        body.putArray("queries").add(query);
        switch(invalid) {
            case "unknown_mode" -> body.put("mode","unknown");
            case "null_mode" -> body.putNull("mode");
            case "missing_mode" -> body.remove("mode");
            case "numeric_mode" -> body.put("mode",1);
            case "unknown_scope" -> body.put("scope","external");
            case "null_queries" -> body.putNull("queries");
            case "missing_queries" -> body.remove("queries");
            case "empty_queries" -> body.putArray("queries");
            case "too_many_queries" -> body.putArray("queries").add(query).add(query).add(query);
            case "zero_generation" -> body.put("generation",0);
            case "negative_context" -> body.put("contextVersion",-1);
            default -> throw new IllegalArgumentException("Unknown fixture");
        }
        var result=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/v2/turns/999999/prepare","semantic-a",body.toString())).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @ParameterizedTest @ValueSource(strings={"null_evidence","missing_evidence","too_many_evidence","unknown_template","long_message"})
    void invalidCompletionEnvelopesAreRejectedBeforeAnyTurnLookup(String invalid) throws Exception {
        var body=mapper.createObjectNode().put("turnId",999999).put("generation",1).put("attemptToken","fixture-token")
                .put("completionId","fixture-complete").put("outcome","completed").put("templateCode","evidence");
        body.putArray("evidenceIds").add("fixture-evidence");
        switch(invalid) {
            case "null_evidence" -> body.putNull("evidenceIds");
            case "missing_evidence" -> body.remove("evidenceIds");
            case "too_many_evidence" -> body.putArray("evidenceIds").add("one").add("two").add("three");
            case "unknown_template" -> body.put("templateCode","unknown");
            case "long_message" -> body.put("message","x".repeat(301));
            default -> throw new IllegalArgumentException("Unknown fixture");
        }
        var result=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/v2/callback","semantic-a",body.toString())).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @ParameterizedTest
    @ValueSource(strings={
        "\"templateCode\":\"evidence\"",
        "\"templateCode\":\"unsupported\",\"count\":794",
        "\"templateCode\":\"unsupported\",\"actorId\":99"
    })
    void noReadConclusionRejectsFactsAndAuthorityBeforeTurnLookup(String extra) throws Exception {
        String body="{\"generation\":1,\"attemptToken\":\"fixture-token\",\"contextVersion\":0,\"completionId\":\"fixture-complete\",\"scope\":\"current\",\"disposition\":\"reset_task\","+extra+"}";
        var result=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/v2/turns/999999/conclude","semantic-a",body)).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @ParameterizedTest
    @ValueSource(strings={
        "{\"eventId\":\"00000000-0000-0000-0000-000000000000\",\"generation\":1,\"actorId\":99}",
        "{\"eventId\":\"00000000-0000-0000-0000-000000000000\",\"generation\":\"1\"}",
        "{\"eventId\":\"not-a-uuid\",\"generation\":1}"
    })
    void claimRejectsExtraAuthorityAndMalformedIdentityBeforeLookup(String body) throws Exception {
        var result=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/v2/turns/999999/claim","semantic-a",body)).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @ParameterizedTest
    @ValueSource(strings={
        "{\"filters\":{\"page\":true}}",
        "{\"filters\":{\"page\":1.5}}",
        "{\"filters\":{\"page\":{}}}",
        "{\"filters\":{\"page\":[]}}",
        "{\"filters\":{\"page\":null}}",
        "{\"filters\":{\"page\":9223372036854775808}}",
        "{\"filters\":{},\"tenantId\":999}",
        "{\"filters\":{\"a\":1,\"b\":2,\"c\":3,\"d\":4,\"e\":5,\"f\":6,\"g\":7}}"
    })
    void legacyReadRejectsInvalidArgumentsBeforeTurnLookup(String arguments) throws Exception {
        var result=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/turns/999999/read","semantic-a",legacyRead(arguments))).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @Test void validLegacyArgumentsReachTheExistingNotFoundBoundary() throws Exception {
        String arguments="{\"query\":\"A반\",\"selectionHandle\":null,\"filters\":{\"page\":2,\"scoreBelow\":\"80\",\"studentId\":9000000000}}";
        var result=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/turns/999999/read","semantic-a",legacyRead(arguments))).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(404);
    }

    @Test void validLegacyWorkerWireStillReadsRealAuthorizedDomainData() throws Exception {
        var login=TenantContextHolder.withinContext("semantic-a",SemanticFixtureDatabase.TENANT_A,
                () -> auth.login(new LoginRequest("semantic_910101","semantic-fixture-only"),new SessionMetadata("legacy-wire-contract",DeviceCategory.PC)));
        var cookie=new Cookie(sessions.getCookieName(),login.sessionId());
        var created=mvc.perform(post("/v1/academy-assistant/conversations").cookie(cookie).header("Origin","http://localhost")
                .header("X-Tenant-Slug","semantic-a").header("Idempotency-Key",UUID.randomUUID().toString())).andReturn();
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        long conversation=mapper.readTree(created.getResponse().getContentAsString()).path("conversationId").asLong();
        var accepted=mvc.perform(post("/v1/academy-assistant/conversations/"+conversation+"/turns").cookie(cookie)
                .header("Origin","http://localhost").header("X-Tenant-Slug","semantic-a").header("Idempotency-Key",UUID.randomUUID().toString())
                .contentType("application/json").content("{\"message\":\"활성 학생 수\"}")).andReturn();
        assertThat(accepted.getResponse().getStatus()).isEqualTo(202);
        long turn=mapper.readTree(accepted.getResponse().getContentAsString()).path("turnId").asLong();String event;
        try (var connection=DATABASE.adminConnection();var query=connection.prepareStatement("SELECT event_id::text FROM academy_assistant_outbox WHERE turn_id=? AND generation=1")) {
            query.setLong(1,turn);try (var rows=query.executeQuery()) { assertThat(rows.next()).isTrue();event=rows.getString(1); }
        }
        var claimed=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/turns/"+turn+"/claim","semantic-a",
                mapper.createObjectNode().put("eventId",event).put("generation",1).toString())).andReturn();
        assertThat(claimed.getResponse().getStatus()).isEqualTo(200);
        var body=mapper.createObjectNode().put("generation",1).put("attemptToken",mapper.readTree(claimed.getResponse().getContentAsString()).path("attemptToken").asText())
                .put("operation","active_student_count").put("lookupId","legacy-wire-domain-proof");
        body.putObject("arguments").putNull("query").putNull("selectionHandle").putObject("filters");
        var result=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/turns/"+turn+"/read","semantic-a",body.toString())).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        var evidence=mapper.readTree(result.getResponse().getContentAsString());
        assertThat(evidence.path("outcome").asText()).isEqualTo("success");
        assertThat(evidence.path("data").path("count").asLong()).isEqualTo(3);
    }

    private String legacyRead(String arguments) {
        return "{\"generation\":1,\"attemptToken\":\"fixture-attempt\",\"operation\":\"active_student_list\",\"arguments\":"+arguments+",\"lookupId\":\"fixture-lookup\"}";
    }
    @ParameterizedTest @ValueSource(strings={"unknown_field","string_version","fraction_version","missing_handle","blank_handle","long_handle","zero_generation","negative_context","missing_token"})
    void invalidSelectionEnvelopesAreRejectedBeforeAnyTurnLookup(String invalid) throws Exception {
        var body=mapper.createObjectNode().put("generation",1).put("attemptToken","fixture-token").put("contextVersion",0).put("handle","fixture-handle");
        switch(invalid) {
            case "unknown_field" -> body.put("resourceId",112);
            case "string_version" -> body.put("contextVersion","0");
            case "fraction_version" -> body.put("contextVersion",0.5);
            case "missing_handle" -> body.remove("handle");
            case "blank_handle" -> body.put("handle"," ");
            case "long_handle" -> body.put("handle","x".repeat(129));
            case "zero_generation" -> body.put("generation",0);
            case "negative_context" -> body.put("contextVersion",-1);
            case "missing_token" -> body.remove("attemptToken");
            default -> throw new IllegalArgumentException(invalid);
        }
        var result=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/v2/turns/999999/selection","semantic-a",body.toString())).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @ParameterizedTest @ValueSource(strings={"unknown_kind","unknown_field","unknown_lookup_field","string_version","fraction_generation","missing_lookup","empty_lookup","too_many","blank_text","long_text","duplicate"})
    void invalidIdentityHintsAreRejectedBeforeMissingTurnLookup(String invalid) throws Exception {
        var body=mapper.createObjectNode().put("generation",1).put("attemptToken","fixture-token").put("contextVersion",0);
        var lookup=mapper.createObjectNode().put("kind","exam").put("text","Title");body.putArray("lookups").add(lookup);
        switch(invalid) {
            case "unknown_kind" -> lookup.put("kind","actor");
            case "unknown_field" -> body.put("tenantId",7);
            case "unknown_lookup_field" -> lookup.put("resourceId",21);
            case "string_version" -> body.put("contextVersion","0");
            case "fraction_generation" -> body.put("generation",1.5);
            case "missing_lookup" -> body.remove("lookups");
            case "empty_lookup" -> body.putArray("lookups");
            case "too_many" -> {var rows=body.putArray("lookups");for(int j=0;j<45;j++)rows.add(lookup);}
            case "blank_text" -> lookup.put("text"," ");
            case "long_text" -> lookup.put("text","x".repeat(201));
            case "duplicate" -> body.putArray("lookups").add(lookup).add(lookup);
            default -> throw new IllegalArgumentException(invalid);
        }
        var result=mvc.perform(SemanticInternalRequests.signedPost("/internal/academy-assistant/v2/turns/999999/identity-hints","semantic-a",body.toString())).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

}
