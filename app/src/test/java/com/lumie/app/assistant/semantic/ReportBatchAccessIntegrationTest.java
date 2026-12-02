package com.lumie.app.assistant.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lumie.auth.adapter.out.config.SessionConfig;
import com.lumie.auth.application.dto.request.LoginRequest;
import com.lumie.auth.application.service.AuthSessionService;
import com.lumie.auth.domain.vo.DeviceCategory;
import com.lumie.auth.domain.vo.SessionMetadata;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.port.out.OmrStoragePort;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@Tag("integration")
class ReportBatchAccessIntegrationTest extends SemanticApiTestBase {
    private static final long EXAM_ID = 910501L;
    private static final long EMPTY_EXAM_ID = 910502L;
    private static final String LOCAL = "semantic-a";
    private static final String FOREIGN = "semantic-b";

    private final MockMvc mvc;
    private final AuthSessionService auth;
    private final SessionConfig sessions;

    @MockitoBean
    private OmrStoragePort storage;

    @Autowired
    ReportBatchAccessIntegrationTest(MockMvc mvc, AuthSessionService auth, SessionConfig sessions) {
        this.mvc = mvc;
        this.auth = auth;
        this.sessions = sessions;
    }

    @Test
    void creationRequiresEveryStudentInScopeAndEveryResultInTheRequestedExam() throws Exception {
        var instructor = login(910103L, LOCAL, SemanticFixtureDatabase.TENANT_A);
        long before = jobCount();

        mvc.perform(withSession(post("/v1/exams/{examId}/reports/batch", EXAM_ID), instructor, LOCAL)
                        .contentType("application/json").content("{\"studentIds\":[910111,910113]}"))
                .andExpect(status().isForbidden());
        mvc.perform(withSession(post("/v1/exams/{examId}/reports/batch", EMPTY_EXAM_ID), instructor, LOCAL)
                        .contentType("application/json").content("{\"studentIds\":[910111]}"))
                .andExpect(status().isNotFound());

        assertThat(jobCount()).isEqualTo(before);
    }

    @Test
    void statusAndZipRequireMatchingExamAndAccessToEveryStoredTarget() throws Exception {
        var instructor = login(910103L, LOCAL, SemanticFixtureDatabase.TENANT_A);
        var ownJob = completedJob("[910111]");
        var mixedJob = completedJob("[910111,910113]");
        var foreign = login(910201L, FOREIGN, SemanticFixtureDatabase.TENANT_B);

        for (String suffix : new String[]{"", "/download"}) {
            String path = "/v1/exams/{examId}/reports/jobs/{jobId}" + suffix;
            mvc.perform(withSession(get(path, EMPTY_EXAM_ID, ownJob), instructor, LOCAL))
                    .andExpect(status().isNotFound());
            mvc.perform(withSession(get(path, EXAM_ID, mixedJob), instructor, LOCAL))
                    .andExpect(status().isForbidden());
            mvc.perform(withSession(get(path, EXAM_ID, ownJob), foreign, FOREIGN))
                    .andExpect(status().isNotFound());
        }
        verifyNoInteractions(storage);

        var owner = login(910101L, LOCAL, SemanticFixtureDatabase.TENANT_A);
        mvc.perform(withSession(get("/v1/exams/{examId}/reports/jobs/{jobId}", EXAM_ID, mixedJob), owner, LOCAL))
                .andExpect(status().isOk());
        byte[] zip = {80, 75, 3, 4};
        when(storage.getObject("report-access-fixture.zip")).thenReturn(zip);
        mvc.perform(withSession(get("/v1/exams/{examId}/reports/jobs/{jobId}", EXAM_ID, ownJob), instructor, LOCAL))
                .andExpect(status().isOk());
        mvc.perform(withSession(get("/v1/exams/{examId}/reports/jobs/{jobId}/download", EXAM_ID, ownJob), instructor, LOCAL))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().bytes(zip));
    }

    @Test
    void creationReplayStillChecksTheCurrentClassScope() throws Exception {
        var instructor = login(910103L, LOCAL, SemanticFixtureDatabase.TENANT_A);
        var idempotencyKey = UUID.randomUUID().toString();
        long before = jobCount();
        var initial = mvc.perform(batchWithKey(instructor, idempotencyKey))
                .andExpect(status().isAccepted()).andReturn().getResponse();
        String jobPath = initial.getHeader("Location");
        assertThat(jobPath).isNotNull();
        mvc.perform(batchWithKey(instructor, idempotencyKey))
                .andExpect(status().isAccepted()).andExpect(content().json(initial.getContentAsString()));
        assertThat(jobCount()).isEqualTo(before + 1);

        try (var connection = DATABASE.adminConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE classes SET teacher_id = 910402 WHERE id = 910301");
            try {
                mvc.perform(batchWithKey(instructor, idempotencyKey)).andExpect(status().isForbidden());
                mvc.perform(withSession(get(jobPath), instructor, LOCAL)).andExpect(status().isForbidden());
                mvc.perform(withSession(get(jobPath + "/download"), instructor, LOCAL)).andExpect(status().isForbidden());
            } finally {
                statement.executeUpdate("UPDATE classes SET teacher_id = 910403 WHERE id = 910301");
            }
        }
        assertThat(jobCount()).isEqualTo(before + 1);
    }

    private MockHttpServletRequestBuilder batchWithKey(Cookie actor, String key) {
        return withSession(post("/v1/exams/{examId}/reports/batch", EXAM_ID), actor, LOCAL)
                .header("Idempotency-Key", key).contentType("application/json")
                .content("{\"studentIds\":[910111]}");
    }

    private Cookie login(long userId, String slug, long tenantId) {
        var login = TenantContextHolder.withinContext(slug, tenantId,
                () -> auth.login(new LoginRequest("semantic_" + userId, "semantic-fixture-only"),
                        new SessionMetadata("report-access-fixture", DeviceCategory.PC)));
        return new Cookie(sessions.getCookieName(), login.sessionId());
    }

    private static MockHttpServletRequestBuilder withSession(MockHttpServletRequestBuilder builder, Cookie cookie, String slug) {
        return builder.cookie(cookie).header("Origin", "http://localhost").header("X-Tenant-Slug", slug);
    }

    private static long completedJob(String students) throws Exception {
        try (var connection = DATABASE.adminConnection();
             var insert = connection.prepareStatement("""
                     INSERT INTO report_generation_jobs (
                         exam_id, tenant_slug, status, total_reports, processed_reports, success_count,
                         student_ids, zip_file_key, zip_expires_at, tenant_id
                     )
                     SELECT 910501, 'semantic-a', 'COMPLETED', jsonb_array_length(targets),
                            jsonb_array_length(targets), jsonb_array_length(targets), targets,
                            'report-access-fixture.zip', now() + interval '1 hour', 910001
                     FROM (SELECT CAST(? AS jsonb) AS targets) fixture
                     RETURNING id
                     """)) {
            insert.setString(1, students);
            try (var rows = insert.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return rows.getLong(1);
            }
        }
    }

    private static long jobCount() throws Exception {
        try (var connection = DATABASE.adminConnection(); var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT count(*) FROM report_generation_jobs")) {
            assertThat(rows.next()).isTrue();
            return rows.getLong(1);
        }
    }
}
