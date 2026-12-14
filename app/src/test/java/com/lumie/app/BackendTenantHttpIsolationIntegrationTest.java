package com.lumie.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.auth.adapter.out.config.SessionConfig;
import com.lumie.auth.application.service.AuthQueryService;
import com.lumie.auth.domain.vo.AuthSession;
import com.lumie.auth.domain.vo.DeviceCategory;
import com.lumie.common.auth.Role;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.student.application.port.out.StudentPersistencePort;
import com.lumie.student.domain.entity.Student;
import jakarta.servlet.http.Cookie;
import org.flywaydb.core.Flyway;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BackendTenantHttpIsolationIntegrationTest extends FullContextTestBase {

    private static final String ROLE = "boundary_http_test";
    private static final String PASSWORD = "boundary_http_test_pw";

    static {
        prepareRestrictedDatabase();
    }

    @DynamicPropertySource
    static void prepareRuntimeCredentials(DynamicPropertyRegistry registry) {
        System.setProperty("lumie.test.db.username", ROLE);
        System.setProperty("lumie.test.db.password", PASSWORD);
        System.setProperty("lumie.test.modulith.schema-initialization.enabled", "false");
        registry.add("lumie.test.db.restricted-role", () -> ROLE);
    }

    @AfterAll
    static void clearRestrictedRuntimeRole() {
        System.clearProperty("lumie.test.db.username");
        System.clearProperty("lumie.test.db.password");
        System.clearProperty("lumie.test.modulith.schema-initialization.enabled");
    }

    @MockitoBean
    AuthQueryService authQueryService;

    @MockitoBean
    OmrStoragePort omrStoragePort;

    @MockitoBean
    com.lumie.file.application.port.out.StoragePort fileStoragePort;

    private final MockMvc mockMvc;
    private final SessionConfig sessionConfig;
    private final ObjectMapper objectMapper;
    private final StudentPersistencePort students;
    private final JdbcTemplate primaryJdbc;
    private final JdbcTemplate readOnlyJdbc;

    BackendTenantHttpIsolationIntegrationTest(MockMvc mockMvc,
                                              SessionConfig sessionConfig,
                                              ObjectMapper objectMapper,
                                              StudentPersistencePort students,
                                              @Qualifier("primaryDataSource") DataSource primaryDataSource,
                                              @Qualifier("readOnlyDataSource") DataSource readOnlyDataSource) {
        this.mockMvc = mockMvc;
        this.sessionConfig = sessionConfig;
        this.objectMapper = objectMapper;
        this.students = students;
        this.primaryJdbc = new JdbcTemplate(primaryDataSource);
        this.readOnlyJdbc = new JdbcTemplate(readOnlyDataSource);
    }

    @Test
    @DisplayName("ATDD-US1-002:example-001 authenticated tenant boundary fails closed")
    void authenticatedClassListCannotExposeAnotherTenantsRow() throws Exception {
        assertThat(primaryJdbc.queryForObject("SELECT current_user", String.class)).isEqualTo(ROLE);
        assertThat(readOnlyJdbc.queryForObject("SELECT current_user", String.class)).isEqualTo(ROLE);
        String first = listClassNames("session-one", "tenant-one", 1L);
        String second = listClassNames("session-two", "tenant-two", 2L);

        assertThat(first).contains("Tenant one class").doesNotContain("Tenant two class");
        assertThat(second).contains("Tenant two class").doesNotContain("Tenant one class");
    }

    @Test
    void deletionLookupSeesItsTenantOutsideTheCommandTransaction() {
        TenantContextHolder.setTenant("tenant-one");
        TenantContextHolder.setTenantId(1L);
        try {
            assertThat(primaryJdbc.queryForObject("SELECT current_user", String.class)).isEqualTo(ROLE);
            assertThat(students.findAllById(List.of(990101L)))
                    .extracting(Student::getId)
                    .containsExactly(990101L);
            assertThat(students.findById(990101L)).isPresent();

            TenantContextHolder.setTenant("tenant-two");
            TenantContextHolder.setTenantId(2L);
            assertThat(students.findAllById(List.of(990101L))).isEmpty();
            assertThat(students.findById(990101L)).isEmpty();
        } finally {
            TenantContextHolder.clear();
        }
    }

    @Test
    void omrPresignSeesOnlyTheAuthenticatedTenantsExam() throws Exception {
        Instant now = Instant.now();
        given(authQueryService.findActiveSession("omr-session")).willReturn(Optional.of(new AuthSession(
                "omr-session", 901L, "Owner", "tenant-one", 1L, Role.OWNER, "test",
                DeviceCategory.UNKNOWN, now, now.plusSeconds(3600))));
        given(omrStoragePort.getPresignedPutUrl(anyString(), eq(900)))
                .willReturn("https://storage.example.invalid/upload");

        presign(990201L).andExpect(status().isOk());
        presign(990202L).andExpect(status().isNotFound());
        presign(990999L).andExpect(status().isNotFound());
        verify(omrStoragePort, times(1)).getPresignedPutUrl(anyString(), eq(900));
    }

    @org.springframework.beans.factory.annotation.Autowired
    com.lumie.exam.application.service.OmrTemplateCallbackProcessor templateCallbacks;

    @Test
    void blankOmrUploadCallbackEditAndConfirmRemainTenantScoped() throws Exception {
        Instant now = Instant.now();
        given(authQueryService.findActiveSession("template-session")).willReturn(Optional.of(new AuthSession(
                "template-session", 901L, "Owner", "tenant-one", 1L, Role.OWNER, "test",
                DeviceCategory.UNKNOWN, now, now.plusSeconds(3600))));
        given(omrStoragePort.getPresignedUrl(anyString())).willReturn("https://storage.example.invalid/blank");
        var buffer = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(100, 100,
                java.awt.image.BufferedImage.TYPE_INT_RGB), "png", buffer);
        byte[] image = buffer.toByteArray();
        given(omrStoragePort.getObject(anyString())).willReturn(image);
        given(fileStoragePort.getObject(anyString())).willAnswer(invocation -> new java.io.ByteArrayInputStream(image));
        var upload = new org.springframework.mock.web.MockMultipartFile("image", "blank.png", "image/png", image);
        String body = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(
                        "/v1/exams/{examId}/omr-template/analyses", 990201L).file(upload)
                .header("Host", "localhost").header("Origin", "http://localhost")
                .header("Idempotency-Key", "template-integration-1")
                .cookie(new Cookie(sessionConfig.getCookieName(), "template-session")))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        long jobId = objectMapper.readTree(body).path("jobId").asLong();
        String digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(image));
        var cells = new java.util.ArrayList<com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerCell>();
        for (int column = 1; column <= 8; column++) for (int digit = 0; digit < 10; digit++) cells.add(
                new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerCell("phone", column * 10, 20 + digit, Integer.toString(digit), null, column, null));
        cells.add(new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerCell("objective", 20, 50, "1", 1, null, null));
        cells.add(new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerCell("objective", 30, 50, "2", 1, null, null));
        var draft = new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerDraft(100, 100, false, null, null, cells);
        var callback = new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback(jobId, 990201L,
                "tenant-one", digest, 1, true, draft, null);
        TenantContextHolder.withinContext("tenant-one", 1L, (Runnable) () -> assertThat(templateCallbacks.process(callback)).isTrue());
        String draftResponse = mockMvc.perform(get("/v1/exams/{examId}/omr-template", 990201L)
                .header("Host", "localhost").cookie(new Cookie(sessionConfig.getCookieName(), "template-session")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode draftJson = objectMapper.readTree(draftResponse);
        long version = draftJson.path("version").asLong();
        String document = draftJson.path("draftDocument").toString();
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/v1/exams/{examId}/omr-template/draft", 990201L)
                .header("Host", "localhost").header("Origin", "http://localhost")
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + version + ",\"document\":" + document + "}")
                .cookie(new Cookie(sessionConfig.getCookieName(), "template-session"))).andExpect(status().isNoContent());
        String updatedResponse = mockMvc.perform(get("/v1/exams/{examId}/omr-template", 990201L)
                .header("Host", "localhost").cookie(new Cookie(sessionConfig.getCookieName(), "template-session")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long updatedVersion = objectMapper.readTree(updatedResponse).path("version").asLong();
        mockMvc.perform(post("/v1/exams/{examId}/omr-template/confirm", 990201L)
                .header("Host", "localhost").header("Origin", "http://localhost").header("Idempotency-Key", "template-confirm-1")
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + updatedVersion + ",\"document\":" + document + ",\"phoneColumns\":[1,2,3,4,5,6,7,8]}")
                .cookie(new Cookie(sessionConfig.getCookieName(), "template-session"))).andExpect(status().isNoContent());
        String confirmed = mockMvc.perform(get("/v1/exams/{examId}/omr-template", 990201L)
                .header("Host", "localhost").cookie(new Cookie(sessionConfig.getCookieName(), "template-session")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(confirmed).path("status").asText()).isEqualTo("CONFIRMED");
        String imagePath = objectMapper.readTree(confirmed).path("confirmedImageUrl").asText();
        assertThat(imagePath).startsWith("/v1/files/").endsWith("/download");
        byte[] fetchedImage = mockMvc.perform(get(imagePath).header("Host", "localhost")
                .cookie(new Cookie(sessionConfig.getCookieName(), "template-session")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(fetchedImage).isEqualTo(image);
        given(authQueryService.findActiveSession("template-other")).willReturn(Optional.of(new AuthSession(
                "template-other", 902L, "Other", "tenant-two", 2L, Role.OWNER, "test",
                DeviceCategory.UNKNOWN, now, now.plusSeconds(3600))));
        mockMvc.perform(get(imagePath).header("Host", "localhost")
                .cookie(new Cookie(sessionConfig.getCookieName(), "template-other")))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/v1/exams/{examId}/omr-template", 990202L)
                .header("Host", "localhost").cookie(new Cookie(sessionConfig.getCookieName(), "template-session")))
                .andExpect(status().isNotFound());
    }

    @Test
    void libraryOmrCreatesAnExamSnapshotAndKeepsTheLibraryTenantScoped() throws Exception {
        Instant now = Instant.now();
        given(authQueryService.findActiveSession("library-owner")).willReturn(Optional.of(new AuthSession(
                "library-owner", 901L, "Owner", "tenant-one", 1L, Role.OWNER, "test",
                DeviceCategory.UNKNOWN, now, now.plusSeconds(3600))));
        given(authQueryService.findActiveSession("library-other")).willReturn(Optional.of(new AuthSession(
                "library-other", 902L, "Other", "tenant-two", 2L, Role.OWNER, "test",
                DeviceCategory.UNKNOWN, now, now.plusSeconds(3600))));
        var owner = new Cookie(sessionConfig.getCookieName(), "library-owner");
        var other = new Cookie(sessionConfig.getCookieName(), "library-other");
        var root = "/v1/omr-templates";
        var created = mockMvc.perform(post(root).header("Host", "localhost").header("Origin", "http://localhost")
                .cookie(owner).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Math OMR\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = objectMapper.readTree(created).path("id").asLong();
        String form = root + "/" + id;

        var buffer = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(100, 100,
                java.awt.image.BufferedImage.TYPE_INT_RGB), "png", buffer);
        byte[] image = buffer.toByteArray();
        given(omrStoragePort.getObject(anyString())).willReturn(image);
        var upload = new org.springframework.mock.web.MockMultipartFile("image", "blank.png", "image/png", image);
        var uploaded = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(
                        form + "/analyses").file(upload).header("Host", "localhost").header("Origin", "http://localhost")
                .header("Idempotency-Key", "library-upload").cookie(owner))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        long jobId = objectMapper.readTree(uploaded).path("jobId").asLong();
        String digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(image));
        var cells = new java.util.ArrayList<com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerCell>();
        for (int column = 1; column <= 8; column++) for (int digit = 0; digit < 10; digit++) cells.add(
                new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerCell(
                        "phone", column * 10, 20 + digit, Integer.toString(digit), null, column, null));
        cells.add(new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerCell("objective", 20, 50, "1", 1, null, null));
        cells.add(new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerCell("objective", 30, 50, "2", 1, null, null));
        var draft = new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerDraft(100, 100, false, null, null, cells);
        var callback = new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback(jobId, jobId,
                "tenant-one", digest, 1, true, draft, null);
        TenantContextHolder.withinContext("tenant-one", 1L, (Runnable) () -> assertThat(templateCallbacks.process(callback)).isTrue());

        var detail = readOmr(form, owner);
        var confirmation = objectMapper.createObjectNode().put("version", detail.path("version").asLong());
        confirmation.set("document", detail.path("draftDocument"));
        var columns = confirmation.putArray("phoneColumns");
        for (int column = 1; column <= 8; column++) columns.add(column);
        mockMvc.perform(post(form + "/confirm").header("Host", "localhost").header("Origin", "http://localhost")
                .header("Idempotency-Key", "library-confirm").cookie(owner).contentType(MediaType.APPLICATION_JSON)
                .content(confirmation.toString())).andExpect(status().isNoContent());

        var confirmed = readOmr(form, owner);
        var request = objectMapper.createObjectNode().put("version", confirmed.path("version").asLong());
        request.set("exam", objectMapper.readTree("""
                {"name":"Library OMR exam","totalQuestions":1,"correctAnswers":{"1":"1"},"questionScores":{"1":2}}
                """));
        mockMvc.perform(post(form + "/exams").header("Host", "localhost").header("Origin", "http://localhost")
                .header("Idempotency-Key", "library-copy").cookie(other).contentType(MediaType.APPLICATION_JSON)
                .content(request.toString())).andExpect(status().isNotFound());
        var exam = mockMvc.perform(post(form + "/exams").header("Host", "localhost").header("Origin", "http://localhost")
                .header("Idempotency-Key", "library-copy").cookie(owner).contentType(MediaType.APPLICATION_JSON)
                .content(request.toString())).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long examId = objectMapper.readTree(exam).path("id").asLong();
        var snapshot = readOmr("/v1/exams/" + examId + "/omr-template", owner);
        assertThat(snapshot.path("confirmedDocument")).isEqualTo(confirmed.path("confirmedDocument"));
        String imagePath = snapshot.path("confirmedImageUrl").asText().substring("/api".length());
        mockMvc.perform(get(imagePath).header("Host", "localhost").cookie(owner)).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().bytes(image));
        mockMvc.perform(get(imagePath).header("Host", "localhost").cookie(other)).andExpect(status().isNotFound());
    }

    @Test
    void studentSessionCannotReadOrWriteOmrRegistrations() throws Exception {
        var now = Instant.now();
        given(authQueryService.findActiveSession("omr-student")).willReturn(Optional.of(new AuthSession(
                "omr-student", 990101L, "Student", "tenant-one", 1L, Role.STUDENT, "test",
                DeviceCategory.UNKNOWN, now, now.plusSeconds(3600))));
        var student = new Cookie(sessionConfig.getCookieName(), "omr-student");

        mockMvc.perform(get("/v1/omr-templates").header("Host", "localhost").cookie(student))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/v1/exams/990201/omr-template").header("Host", "localhost").cookie(student))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/v1/omr-templates").header("Host", "localhost").header("Origin", "http://localhost")
                .cookie(student).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Forbidden form\"}"))
                .andExpect(status().isForbidden());
    }

    private JsonNode readOmr(String path, Cookie session) throws Exception {
        return objectMapper.readTree(mockMvc.perform(get(path).header("Host", "localhost").cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private org.springframework.test.web.servlet.ResultActions presign(Long examId) throws Exception {
        return mockMvc.perform(post("/v1/exams/{examId}/results/omr/batch/presign", examId)
                .header("Host", "localhost")
                .header("Origin", "http://localhost")
                .header("Idempotency-Key", "omr-presign-" + examId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileNames\":[\"sheet.jpg\"]}")
                .cookie(new Cookie(sessionConfig.getCookieName(), "omr-session")));
    }

    private String listClassNames(String sessionId, String tenantSlug, Long tenantId) throws Exception {
        Instant now = Instant.now();
        given(authQueryService.findActiveSession(sessionId)).willReturn(Optional.of(new AuthSession(
                sessionId, 901L, "Owner", tenantSlug, tenantId, Role.OWNER, "test",
                DeviceCategory.UNKNOWN, now, now.plusSeconds(3600))));

        String body = mockMvc.perform(get("/v1/classes")
                        .header("Host", "localhost")
                        .cookie(new Cookie(sessionConfig.getCookieName(), sessionId)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode content = objectMapper.readTree(body).path("items");
        assertThat(content.isArray()).isTrue();
        return content.toString();
    }

    private static void prepareRestrictedDatabase() {
        try (var connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("""
                    DO $$ BEGIN
                      IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'lumie_app') THEN
                        CREATE ROLE lumie_app NOSUPERUSER NOBYPASSRLS;
                      END IF;
                      IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'postgres') THEN
                        CREATE ROLE postgres NOSUPERUSER NOBYPASSRLS;
                      END IF;
                    END $$;
                    """);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to prepare migration roles", e);
        }

        var configuration = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration/public")
                .baselineOnMigrate(true)
                .baselineVersion("0");
        configuration.getConfigurationExtension(PostgreSQLConfigurationExtension.class)
                .setTransactionalLock(false);
        configuration.load().migrate();

        try (var connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("CREATE ROLE " + ROLE + " LOGIN PASSWORD '" + PASSWORD
                    + "' NOSUPERUSER NOBYPASSRLS");
            statement.execute("GRANT USAGE ON SCHEMA public TO " + ROLE);
            statement.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO " + ROLE);
            statement.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO " + ROLE);
            statement.execute("INSERT INTO tenants (id, slug, name, status, plan_id) "
                    + "VALUES (1, 'tenant-one', 'Tenant One', 'ACTIVE', 'BASIC'), "
                    + "(2, 'tenant-two', 'Tenant Two', 'ACTIVE', 'BASIC') ON CONFLICT (id) DO NOTHING");
            statement.execute("INSERT INTO classes (id, name, tenant_id) "
                    + "VALUES (990001, 'Tenant one class', 1), (990002, 'Tenant two class', 2) "
                    + "ON CONFLICT (id) DO NOTHING");
            statement.execute("INSERT INTO users (id, user_login_id, password_hash, name, role, tenant_id) "
                    + "VALUES (990101, 'boundary_student_990101', 'test-hash', 'Boundary Student', 'STUDENT', 1)");
            statement.execute("INSERT INTO students (id, user_id, user_login_id, is_active, tenant_id) "
                    + "VALUES (990101, 990101, 'boundary_student_990101', false, 1)");
            statement.execute("""
                    INSERT INTO exams (id, name, category, grading_type, grade_scale,
                                       total_questions, correct_answers, question_scores, tenant_id, source)
                    VALUES (990201, 'Tenant one exam', 'GRADED', 'ABSOLUTE', 'NINE_GRADE', 1,
                            '{"1":"1"}'::jsonb, '{"1":2}'::jsonb, 1, 'EXAM_MANAGEMENT'),
                           (990202, 'Tenant two exam', 'GRADED', 'ABSOLUTE', 'NINE_GRADE', 1,
                            '{"1":"1"}'::jsonb, '{"1":2}'::jsonb, 2, 'EXAM_MANAGEMENT')
                    ON CONFLICT (id) DO NOTHING
                    """);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to prepare tenant HTTP fixtures", e);
        }
    }
}
