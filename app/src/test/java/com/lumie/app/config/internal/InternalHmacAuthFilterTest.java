package com.lumie.app.config.internal;

import com.lumie.tenant.api.TenantService;
import com.lumie.tenant.api.TenantService.TenantData;
import com.lumie.tenant.api.TenantStatus;
import jakarta.servlet.FilterChain;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import com.lumie.common.exception.ProblemResponseWriter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InternalHmacAuthFilterTest {

    private final ExposedInternalHmacAuthFilter filter = new ExposedInternalHmacAuthFilter(
            new InternalAuthProperties("test-secret-that-is-long-enough-for-hmac", null, false),
            mock(TenantService.class));

    @Test
    void protectsEveryInternalRoute() {
        assertThat(filter.shouldSkip("/internal/v1/tenant-context")).isFalse();
        assertThat(filter.shouldSkip("/internal/v1/jobs/complete")).isFalse();
        assertThat(filter.shouldSkip("/v1/login")).isTrue();
    }

    @Test
    void aMissingChatbotKeyDoesNotGrantTheSharedInternalCredentialChatbotAccess() throws Exception {
        String shared = "shared-hmac-fixture-that-is-long-enough";
        var tenants = mock(TenantService.class);
        var auth = new ExposedInternalHmacAuthFilter(new InternalAuthProperties(shared, null, false), tenants);
        auth.init();
        long timestamp = Instant.now().getEpochSecond();
        var signature = hmac(shared, timestamp + "\nfixture\n{}");
        var chain = mock(FilterChain.class);

        auth.doFilter(request("POST", "/internal/chatbot/v2/turns/4/claim", timestamp, signature),
                new MockHttpServletResponse(), chain);

        verifyNoInteractions(chain, tenants);
    }

    @Test
    void dedicatedChatbotSignatureAuthorizesOnlyItsServiceAndExactRoute() throws Exception {
        String shared = "shared-hmac-fixture-that-is-long-enough";
        String dedicated = "assistant-hmac-fixture-that-is-distinct";
        String route = "/internal/chatbot/v2/turns/4/claim";
        TenantService tenants = mock(TenantService.class);
        when(tenants.getTenantBySlug("fixture")).thenReturn(Optional.of(
                new TenantData(7L, "fixture", "Fixture", TenantStatus.ACTIVE, null, null, null)));
        var scoped = new ExposedInternalHmacAuthFilter(new InternalAuthProperties(shared, dedicated, false), tenants);
        scoped.init();

        long timestamp = Instant.now().getEpochSecond();
        String scope = "chatbot-v1\nPOST\n" + route + "\n";
        String suffix = timestamp + "\nfixture\n{}";
        String assistantSignature = hmac(dedicated, scope + suffix);
        String legacySignature = hmac(shared, suffix);

        scoped.doFilter(request("POST", route, timestamp, assistantSignature), new MockHttpServletResponse(),
                (request, response) -> assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                        .extracting("authority").containsExactly("ROLE_INTERNAL_CHATBOT"));
        scoped.doFilter(request("POST", "/internal/v1/jobs/complete", timestamp, legacySignature),
                new MockHttpServletResponse(),
                (request, response) -> assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                        .extracting("authority").containsExactly("ROLE_INTERNAL"));

        var rejected = mock(FilterChain.class);
        scoped.doFilter(request("POST", route, timestamp, legacySignature), new MockHttpServletResponse(), rejected);
        scoped.doFilter(request("GET", route, timestamp, assistantSignature), new MockHttpServletResponse(), rejected);
        scoped.doFilter(request("POST", route.replace("/claim", "/finalize"), timestamp, assistantSignature),
                new MockHttpServletResponse(), rejected);
        verifyNoInteractions(rejected);
    }

    private static MockHttpServletRequest request(String method, String route, long timestamp, String signature) {
        var request = new MockHttpServletRequest(method, route);
        request.addHeader("X-Tenant-Slug", "fixture");
        request.addHeader("X-Timestamp", Long.toString(timestamp));
        request.addHeader("X-Signature", signature);
        request.setContent("{}".getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private static String hmac(String key, String input) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
    }

    private static final class ExposedInternalHmacAuthFilter extends InternalHmacAuthFilter {
        private ExposedInternalHmacAuthFilter(InternalAuthProperties properties, TenantService tenantService) {
            super(mock(ProblemResponseWriter.class), properties, tenantService);
        }

        private boolean shouldSkip(String path) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            return shouldNotFilter(request);
        }
    }
}
