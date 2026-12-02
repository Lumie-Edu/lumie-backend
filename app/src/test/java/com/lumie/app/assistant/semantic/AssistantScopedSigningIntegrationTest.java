package com.lumie.app.assistant.semantic;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@Tag("integration")
@TestPropertySource(properties = "lumie.internal.assistant-hmac-secret=" + AssistantScopedSigningIntegrationTest.KEY)
class AssistantScopedSigningIntegrationTest extends SemanticApiTestBase {
    static final String KEY = "synthetic-assistant-dedicated-signing-key";
    private final MockMvc mvc;

    @Autowired
    AssistantScopedSigningIntegrationTest(MockMvc mvc) {
        this.mvc = mvc;
    }

    @Test
    void dedicatedSignerIsRequiredAndCanReachBothAssistantControllers() throws Exception {
        String body = "{\"eventId\":\"00000000-0000-0000-0000-000000000000\",\"generation\":1}";
        for (String prefix : new String[]{"/internal/academy-assistant", "/internal/academy-assistant/v2"}) {
            String path = prefix + "/turns/999999/claim";
            mvc.perform(SemanticInternalRequests.signedPost(path, "semantic-a", body))
                    .andExpect(status().isUnauthorized());
            mvc.perform(SemanticInternalRequests.signedAssistantPost(path, "semantic-a", body, KEY))
                    .andExpect(status().isNotFound());
        }
    }
}
