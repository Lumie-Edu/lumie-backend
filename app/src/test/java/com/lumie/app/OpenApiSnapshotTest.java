package com.lumie.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Producer-side OpenAPI drift gate. Fetches {@code /v3/api-docs} from the full app
 * context and compares it (normalized) to a committed snapshot. A BE controller/DTO
 * change that alters the contract fails this test until the snapshot is regenerated —
 * the explicit, reviewable update that keeps the spec honest. This is the BE half of the
 * codegen drift defense; FE CI compares this golden with its openapi.json, then
 * verifies that generated clients match that frontend snapshot.
 *
 * <p>Regenerate after an intended contract change:
 * {@code ./gradlew :app:test --tests '*OpenApiSnapshotTest' -DupdateOpenApiSnapshot=true}
 * then review the diff and commit {@code app/src/test/resources/openapi/api-docs.json}.
 *
 * <p>Shares one cached context with the other full-context tests via
 * {@link FullContextTestBase}. The runtime-dependent {@code servers} block is stripped
 * before comparison.
 */
class OpenApiSnapshotTest extends FullContextTestBase {

    private static final Path SNAPSHOT = Path.of("src/test/resources/openapi/api-docs.json");

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .enable(SerializationFeature.INDENT_OUTPUT);

    private final MockMvc mockMvc;

    OpenApiSnapshotTest(@Autowired MockMvc mockMvc) {
        this.mockMvc = mockMvc;
    }

    @Test void legacyScalarFilterSchemaDescribesTheActualWireValues() throws Exception {
        var raw=mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var schemas=MAPPER.readTree(raw).path("components").path("schemas");
        var arguments=schemas.path("LegacyReadArguments");
        var filter=arguments.path("properties").path("filters").path("additionalProperties");
        if (filter.has("$ref")) filter=schemas.path(filter.path("$ref").asText().replace("#/components/schemas/",""));
        assertThat(filter.has("type")).as("Scalar union must not also require an object").isFalse();
        assertThat(filter.path("oneOf")).hasSize(2);
        var types=new java.util.HashSet<String>();filter.path("oneOf").forEach(item -> types.add(item.path("type").asText()));
        assertThat(types).containsExactlyInAnyOrder("string","integer");
        assertThat(arguments.path("additionalProperties").asBoolean(true)).isFalse();
        assertThat(arguments.path("properties").path("query").path("nullable").asBoolean()).isTrue();
        assertThat(arguments.path("properties").path("selectionHandle").path("nullable").asBoolean()).isTrue();
        assertThat(arguments.path("properties").path("filters").path("maxProperties").asInt()).isEqualTo(6);
    }

    @Test
    void chatbotContractDescribesAsyncAndNullableResponses() throws Exception {
        var raw = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var spec = MAPPER.readTree(raw);
        var paths = spec.path("paths");
        var conversations = paths.path("/v1/chatbot/conversations");
        assertThat(conversations.path("post").path("responses").has("201")).isTrue();
        var conversation = paths.path("/v1/chatbot/conversations/{conversationId}");
        assertThat(conversation.path("get").path("responses").has("200")).isTrue();
        assertThat(conversation.path("delete").path("responses").has("204")).isTrue();
        var turns = paths.path("/v1/chatbot/conversations/{conversationId}/turns");
        assertThat(turns.path("post").path("responses").has("202")).isTrue();
        var schemas = spec.path("components").path("schemas");
        var payload = schemas.path("TurnResponse").path("properties").path("response");
        if (payload.has("$ref")) {
            payload = schemas.path(payload.path("$ref").asText().replace("#/components/schemas/", ""));
        }
        assertThat(payload.path("nullable").asBoolean()).isTrue();
        assertThat(payload.path("type").asText()).isEqualTo("object");
    }

    @Test
    void goldenReviewImportSchemaRejectsAnEmptyBatch() throws Exception {
        var raw = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var items = MAPPER.readTree(raw).path("components").path("schemas")
                .path("ImportOmrQualityReviewsRequest").path("properties").path("items");
        assertThat(items.path("minItems").asInt()).isEqualTo(1);
        assertThat(items.path("maxItems").asInt()).isEqualTo(6000);
    }

    @Test
    @DisplayName("ATDD-US1-003:example-001 shared contract drift blocks integration")
    void specMatchesCommittedSnapshot() throws Exception {
        final String raw = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        final String current = normalize(raw);

        if (Boolean.getBoolean("updateOpenApiSnapshot")) {
            Files.createDirectories(SNAPSHOT.getParent());
            Files.writeString(SNAPSHOT, current, StandardCharsets.UTF_8);
            return;
        }

        assertThat(Files.exists(SNAPSHOT))
                .as("The committed OpenAPI snapshot is missing; regenerate it explicitly.")
                .isTrue();

        final String committed = normalize(Files.readString(SNAPSHOT, StandardCharsets.UTF_8));
        assertThat(current)
                .as("OpenAPI contract drifted from the committed snapshot. Review the change; if "
                        + "intended, regenerate with `./gradlew :app:test --tests '*OpenApiSnapshotTest' "
                        + "-DupdateOpenApiSnapshot=true` and commit app/src/test/resources/openapi/api-docs.json.")
                .isEqualTo(committed);
    }

    /**
     * Canonical JSON, minus the runtime-dependent {@code servers} block. Reads into a
     * {@code Map} (not a {@code JsonNode}) so {@code ORDER_MAP_ENTRIES_BY_KEYS} actually
     * sorts every object's keys recursively — springdoc emits some property maps in a
     * non-deterministic order across boots, which would otherwise cause false drift.
     */
    @SuppressWarnings("unchecked")
    private static String normalize(String json) throws Exception {
        final Map<String, Object> root = MAPPER.readValue(json, Map.class);
        root.remove("servers");
        return MAPPER.writeValueAsString(root);
    }
}
