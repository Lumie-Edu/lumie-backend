package com.lumie.app.config.internal;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.exception.ProblemResponseWriter;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.tenant.api.TenantService;
import com.lumie.tenant.api.TenantService.TenantData;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.annotation.PostConstruct;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * Authenticates {@code /internal/**} endpoints via shared-secret HMAC-SHA256.
 *
 * <p>Required headers on every request:
 * <ul>
 *   <li>{@code X-Tenant-Slug} — non-blank tenant slug. <b>Bound into the signature</b>:
 *       the filter recomputes the HMAC using this header value, so a request whose
 *       header doesn't match the tenant the caller signed for fails verification.
 *       This blocks a worker authorized for tenant A from acting on tenant B.</li>
 *   <li>{@code X-Timestamp}  — Unix seconds; rejected if skewed more than 300s.</li>
 *   <li>{@code X-Signature}  — hex-encoded
 *       HMAC-SHA256({@code timestamp + "\n" + tenantSlug + "\n" + body}).</li>
 * </ul>
 *
 * <p>With a dedicated assistant key configured, assistant requests prepend the assistant
 * signing audience, method and exact request target to the signature input.
 *
 * <p>On verification success, the {@link SecurityContextHolder} is populated
 * with a synthetic {@code ROLE_INTERNAL} authentication so the
 * {@code SecurityFilterChain.authenticated()} rule passes.
 *
 * <p>The body is buffered through {@link CachedBodyHttpServletRequest} so the
 * downstream controller can still read the {@code @RequestBody}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InternalHmacAuthFilter extends OncePerRequestFilter {

    public static final String SIGNATURE_HEADER = "X-Signature";
    public static final String TIMESTAMP_HEADER = "X-Timestamp";
    public static final String TENANT_SLUG_HEADER = "X-Tenant-Slug";

    private final ProblemResponseWriter problems;
    private static final String INTERNAL_PATH_PREFIX = "/internal/";
    private static final String CHATBOT_PATH_PREFIX = "/internal/chatbot/";
    private static final String CHATBOT_SIGNING_AUDIENCE = "chatbot-v1";
    private static final long MAX_TIMESTAMP_SKEW_SECONDS = 300L;
    private static final long MAX_BODY_BYTES = 1L * 1024 * 1024; // 1 MiB
    private static final int MIN_SECRET_BYTES = 32;
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String INTERNAL_PRINCIPAL = "internal-service";

    private final InternalAuthProperties properties;
    private final TenantService tenantService;
    private SecretKeySpec keySpec;
    private SecretKeySpec chatbotKeySpec;

    @PostConstruct
    void init() {
        byte[] secretBytes = properties.hmacSecret().getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "lumie.internal.hmac-secret must be at least "
                            + MIN_SECRET_BYTES + " bytes; got " + secretBytes.length);
        }
        this.keySpec = new SecretKeySpec(secretBytes, HMAC_ALGORITHM);
        String chatbotSecret = properties.chatbotHmacSecret();
        if (!isBlank(chatbotSecret)) {
            byte[] chatbotBytes = chatbotSecret.getBytes(StandardCharsets.UTF_8);
            if (chatbotBytes.length < MIN_SECRET_BYTES || MessageDigest.isEqual(secretBytes, chatbotBytes)) {
                throw new IllegalStateException("Chatbot HMAC requires a distinct key of at least 32 bytes");
            }
            this.chatbotKeySpec = new SecretKeySpec(chatbotBytes, HMAC_ALGORITHM);
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith(INTERNAL_PATH_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        boolean chatbotRequest = request.getRequestURI().startsWith(CHATBOT_PATH_PREFIX);
        if (chatbotRequest && chatbotKeySpec == null && !properties.allowLegacyChatbotSigning()) {
            reject(request, response, "chatbot signing key is not configured");
            return;
        }

        String tenantSlug = request.getHeader(TENANT_SLUG_HEADER);
        if (isBlank(tenantSlug)) {
            reject(request, response, "missing X-Tenant-Slug header");
            return;
        }

        String timestampHeader = request.getHeader(TIMESTAMP_HEADER);
        long timestamp;
        try {
            timestamp = Long.parseLong(timestampHeader);
        } catch (NumberFormatException | NullPointerException e) {
            reject(request, response, "missing or invalid X-Timestamp header");
            return;
        }

        long now = Instant.now().getEpochSecond();
        if (timestamp < now - MAX_TIMESTAMP_SKEW_SECONDS || timestamp > now + MAX_TIMESTAMP_SKEW_SECONDS) {
            reject(request, response, "timestamp skew too large");
            return;
        }

        String providedSignature = request.getHeader(SIGNATURE_HEADER);
        if (isBlank(providedSignature)) {
            reject(request, response, "missing X-Signature header");
            return;
        }

        long contentLength = request.getContentLengthLong();
        if (contentLength > MAX_BODY_BYTES) {
            reject(request, response, "body too large");
            return;
        }
        byte[] body = readBoundedBody(request, MAX_BODY_BYTES);
        if (body == null) {
            reject(request, response, "body too large");
            return;
        }
        CachedBodyHttpServletRequest wrapped = new CachedBodyHttpServletRequest(request, body);

        boolean scopedSignature = chatbotRequest && chatbotKeySpec != null;
        String route = scopedSignature
                ? CHATBOT_SIGNING_AUDIENCE + "\n" + request.getMethod() + "\n" + request.getRequestURI()
                        + (request.getQueryString() == null ? "" : "?" + request.getQueryString()) + "\n"
                : "";
        String expectedSignature = computeSignature(scopedSignature ? chatbotKeySpec : keySpec, route, timestamp, tenantSlug, body);
        if (!constantTimeEquals(expectedSignature, providedSignature.toLowerCase(Locale.ROOT))) {
            reject(request, response, "signature mismatch");
            return;
        }

        // Slug is verified via HMAC payload binding at this point. Resolve to tenantId
        // so RLS sees a populated context — setTenant alone leaves rows invisible.
        TenantData tenant = tenantService.getTenantBySlug(tenantSlug).orElse(null);
        if (tenant == null || !tenant.isActive()) {
            reject(request, response, "unknown or inactive tenant");
            return;
        }

        SecurityContextHolder.getContext().setAuthentication(
                new PreAuthenticatedAuthenticationToken(
                        chatbotRequest ? CHATBOT_SIGNING_AUDIENCE : INTERNAL_PRINCIPAL,
                        null,
                        List.of(new SimpleGrantedAuthority(chatbotRequest ? "ROLE_INTERNAL_CHATBOT" : "ROLE_INTERNAL")))
        );
        TenantContextHolder.setTenant(tenant.slug());
        TenantContextHolder.setTenantId(tenant.id());

        try {
            chain.doFilter(wrapped, response);
        } finally {
            SecurityContextHolder.clearContext();
            TenantContextHolder.clear();
        }
    }

    private String computeSignature(SecretKeySpec key, String route, long timestamp, String tenantSlug, byte[] body) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(key);
            mac.update(route.getBytes(StandardCharsets.UTF_8));
            mac.update(Long.toString(timestamp).getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '\n');
            mac.update(tenantSlug.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '\n');
            mac.update(body);
            return toHex(mac.doFinal());
        } catch (Exception e) {
            throw new IllegalStateException("HMAC computation failed", e);
        }
    }

    private static byte[] readBoundedBody(HttpServletRequest request, long limit) throws IOException {
        try (var in = request.getInputStream();
             var out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            long total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > limit) {
                    return null;
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static boolean constantTimeEquals(String expected, String provided) {
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.US_ASCII),
                provided.getBytes(StandardCharsets.US_ASCII));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, String reason) throws IOException {
        log.warn("Rejected /internal/** request: {}", reason);
        problems.write(request, response, HttpServletResponse.SC_UNAUTHORIZED,
                CommonErrorCode.UNAUTHORIZED.getCode(), "Unauthorized internal request");
    }
}
