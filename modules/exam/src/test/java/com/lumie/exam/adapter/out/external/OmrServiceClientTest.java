package com.lumie.exam.adapter.out.external;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.port.out.OmrServicePort;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrIssue;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import com.lumie.exam.domain.vo.OmrTemplateDocument.CornerMark;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OmrServiceClientTest {

    private HttpServer server;
    private OmrServiceClient client;
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> tenant = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            tenant.set(exchange.getRequestHeaders().getFirst("X-Tenant-Slug"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"totalScore\":4,\"grade\":2,\"phoneNumber\":\"12345678\",\"results\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.start();
        client = new OmrServiceClient(RestClient.builder(), new ObjectMapper());
        ReflectionTestUtils.setField(client, "gradingServiceUrl",
                "http://" + server.getAddress().getAddress().getHostAddress() + ":" + server.getAddress().getPort());
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void previewSendsSignedTenantBoundMultipartAndHandlesWorkerFailures() {
        var status = new java.util.concurrent.atomic.AtomicInteger(200);
        server.createContext("/api/temp/grading/assignment-preview", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            tenant.set(exchange.getRequestHeaders().getFirst("X-Tenant-Slug"));
            assertThat(exchange.getRequestHeaders().getFirst("X-Signature")).hasSize(64);
            assertThat(exchange.getRequestHeaders().getFirst("X-Timestamp")).isNotBlank();
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = "{\"1\":\"2\",\"2\":null}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        ReflectionTestUtils.setField(client, "signingSecret", "test-preview-secret");
        var layout = new OmrServicePort.RegisteredLayout(100, 80, List.of(),
                List.of(1, 2, 3, 4, 5, 6, 7, 8), "a".repeat(64), List.of());
        var form = new OmrServicePort.RegisteredForm(layout, "blank".getBytes(StandardCharsets.UTF_8));
        var result = client.previewAssignment("photo".getBytes(StandardCharsets.UTF_8), "academy", 2, form);
        assertThat(result).containsEntry("1", "2").containsEntry("2", null);
        assertThat(tenant.get()).isEqualTo("academy");
        assertThat(requestBody.get()).contains("photo", "blank", "question_count");
        status.set(422);
        assertThatThrownBy(() -> client.previewAssignment(new byte[]{1}, "academy", 2, form))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ExamErrorCode.OMR_PHOTO_UNREADABLE));
        status.set(503);
        assertThatThrownBy(() -> client.previewAssignment(new byte[]{1}, "academy", 2, form))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ExamErrorCode.OMR_PHOTO_UNAVAILABLE));
    }

    @Test
    void validatesThePrintableReferenceWithTenantAndRequiresAResponse() {
        var response = new AtomicReference<>("[{\"code\":\"OUTSIDE\",\"question\":1,\"cell\":4}]");
        server.createContext("/api/temp/grading/validate-form", exchange -> {
            tenant.set(exchange.getRequestHeaders().getFirst("X-Tenant-Slug"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var body = exchange.getResponseBody()) {
                body.write(bytes);
            }
        });
        var columns = List.of(1, 2, 3, 4, 5, 6, 7, 8);
        var document = new OmrTemplateDocument(100, 100, List.of(), columns, null, null, List.of(
                new CornerMark(5, 5, 4, 4), new CornerMark(95, 5, 4, 4),
                new CornerMark(95, 95, 4, 4), new CornerMark(5, 95, 4, 4)));
        byte[] reference = "printed-image".getBytes(StandardCharsets.UTF_8);
        var digest = "a".repeat(64);
        assertThat(client.validateForm(reference, "academy", digest, document, columns))
                .containsExactly(new OmrIssue("OUTSIDE", 1, null, 4));
        assertThat(tenant.get()).isEqualTo("academy");
        assertThat(requestBody.get()).contains("printed-image", "cornerMarks", "phoneColumns", digest);
        for (var invalid : List.of("null", "{broken")) {
            response.set(invalid);
            assertThatThrownBy(() -> client.validateForm(reference, "academy", digest, document, columns))
                    .isInstanceOfSatisfying(BusinessException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.OMR_GRADING_FAILED));
        }
    }

    @Test
    void registeredMultipartCarriesTheConfirmedFormAndTenantOnItsOwnRoute() {
        var layout = new OmrServicePort.RegisteredLayout(100, 80, List.of(),
                List.of(1, 2, 3, 4, 5, 6, 7, 8), "a".repeat(64), null);
        var form = new OmrServicePort.RegisteredForm(layout, "synthetic-blank".getBytes(StandardCharsets.UTF_8));

        var result = client.gradeRegisteredOmrImage(new byte[]{1}, "academy",
                Map.of("1", "2"), Map.of("1", 4), Map.of("1", "SHORT"), form);

        assertThat(path.get()).isEqualTo("/api/temp/grading/registered");
        assertThat(tenant.get()).isEqualTo("academy");
        assertThat(requestBody.get()).contains("synthetic-blank", layout.digest(), "phoneColumns");
        assertThat(result.totalScore()).isEqualTo(4);
    }

    @Test
    void keepsSerializationFailureAsCause() {
        ObjectMapFailure failure = new ObjectMapFailure();
        OmrServiceClient broken = new OmrServiceClient(RestClient.builder(), failure);
        ReflectionTestUtils.setField(broken, "gradingServiceUrl",
                "http://" + server.getAddress().getAddress().getHostAddress() + ":" + server.getAddress().getPort());

        assertThatThrownBy(() -> broken.gradeRegisteredOmrImage(new byte[]{1}, "academy",
                Map.of("1", "2"), Map.of(), Map.of(), new OmrServicePort.RegisteredForm(null, new byte[]{1})))
                .isInstanceOfSatisfying(BusinessException.class, exception -> {
                    assertThat(exception.getErrorCode()).isEqualTo(ExamErrorCode.OMR_GRADING_FAILED);
                    assertThat(exception.getCause()).isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
                });
    }

    @Test
    void handwritingRequestCarriesTenantAndOptionalNameRegion() {
        var response = new AtomicReference<>("{\"name\":\"홍길동\",\"phone\":\"12345678\"}");
        server.createContext("/api/temp/grading/handwriting", exchange -> {
            tenant.set(exchange.getRequestHeaders().getFirst("X-Tenant-Slug"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var body = exchange.getResponseBody()) {
                body.write(bytes);
            }
        });
        var layout = new OmrServicePort.RegisteredLayout(100, 100, List.of(),
                List.of(1, 2, 3, 4, 5, 6, 7, 8), "a".repeat(64), List.of());
        var registered = new OmrServicePort.RegisteredForm(layout, "print".getBytes(StandardCharsets.UTF_8));
        var form = new OmrServicePort.HandwritingForm(registered, new OmrTemplateDocument.NameBox(0.1, 0.2, 0.3, 0.4));
        assertThat(client.readHandwriting(new byte[]{1}, "academy", form))
                .isEqualTo(new OmrServicePort.HandwritingReading("홍길동", "12345678"));
        assertThat(tenant.get()).isEqualTo("academy");
        assertThat(requestBody.get()).contains("name_box", "phoneColumns", "print");

        var noName = new OmrServicePort.HandwritingForm(registered, null);
        for (String invalid : List.of("null", "{broken")) {
            response.set(invalid);
            assertThatThrownBy(() -> client.readHandwriting(new byte[]{1}, "academy", noName))
                    .isInstanceOfSatisfying(BusinessException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.OMR_HANDWRITING_UNAVAILABLE));
            assertThat(requestBody.get()).doesNotContain("name_box");
        }
    }

    private static class ObjectMapFailure extends ObjectMapper {
        @Override
        public String writeValueAsString(Object value) throws com.fasterxml.jackson.core.JsonProcessingException {
            throw new com.fasterxml.jackson.core.JsonProcessingException("serialization failed") {};
        }
    }
}
