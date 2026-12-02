package com.lumie.app.assistant.semantic;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

final class SemanticInternalRequests {
    private SemanticInternalRequests() {}

    static MockHttpServletRequestBuilder signedPost(String path,String tenant,String body) throws Exception {
        return signedPost(path, tenant, body, SemanticApiTestBase.HMAC_SECRET, "");
    }

    static MockHttpServletRequestBuilder signedAssistantPost(String path, String tenant, String body,
                                                              String key) throws Exception {
        return signedPost(path, tenant, body, key, "academy-assistant-v1\nPOST\n" + path + "\n");
    }

    private static MockHttpServletRequestBuilder signedPost(String path, String tenant, String body,
                                                            String key, String routePrefix) throws Exception {
        String timestamp=Long.toString(Instant.now().getEpochSecond());
        Mac mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        String signature=HexFormat.of().formatHex(mac.doFinal((routePrefix+timestamp+"\n"+tenant+"\n"+body).getBytes(StandardCharsets.UTF_8)));
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Tenant-Slug",tenant).header("X-Timestamp",timestamp).header("X-Signature",signature);
    }
}
