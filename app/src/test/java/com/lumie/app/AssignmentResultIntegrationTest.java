package com.lumie.app;

import com.lumie.assignment.domain.entity.Assignment;
import com.lumie.assignment.domain.entity.AssignmentSubmission;
import com.lumie.assignment.application.port.out.AssignmentPersistencePort;
import com.lumie.assignment.application.port.out.AssignmentSubmissionPersistencePort;
import com.lumie.assignment.application.service.AssignmentCommandService;
import com.lumie.assignment.domain.vo.AssignmentStatus;
import com.lumie.assignment.domain.vo.SubmissionMode;
import com.lumie.assignment.domain.vo.EvaluationMode;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.dto.request.UpdateQuestionAnswerRequest;
import com.lumie.exam.application.service.ResultCommandService;
import com.lumie.exam.application.service.ExamCommandService;
import com.lumie.exam.application.service.ExamSummaryStatisticsService;
import com.lumie.exam.application.service.StudentGradeQueryService;
import com.lumie.exam.application.dto.request.UpdateExamRequest;
import com.lumie.exam.api.ExamService;
import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.application.service.OmrGradingFormService;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import com.lumie.exam.domain.vo.OmrTemplateCell;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import com.lumie.exam.domain.vo.OmrTemplateDocument.CornerMark;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.ExamResult;
import com.lumie.exam.domain.entity.QuestionResult;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import jakarta.persistence.EntityManager;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import com.lumie.common.paging.PageQuery;
import static org.assertj.core.api.Assertions.*;

@Tag("integration")
class AssignmentResultIntegrationTest extends FullContextTestBase {
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @Autowired ExamPersistencePort exams;
    @Autowired ExamResultPersistencePort results;
    @Autowired AssignmentPersistencePort assignments;
    @Autowired AssignmentCommandService assignmentCommands;
    @Autowired AssignmentSubmissionPersistencePort submissions;
    @Autowired ResultCommandService commands;
    @Autowired ExamCommandService examCommands;
    @Autowired ExamService examApi;
    @Autowired OmrTemplateRegistrationPersistencePort forms;
    @Autowired OmrGradingFormService gradingForms;
    @Autowired StudentGradeQueryService grades;
    @Autowired ExamSummaryStatisticsService statistics;

    @BeforeAll
    static void migrate() throws Exception {
        try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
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
        }
        var config = Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration/public").baselineOnMigrate(true).baselineVersion("0");
        config.getConfigurationExtension(PostgreSQLConfigurationExtension.class).setTransactionalLock(false);
        config.load().migrate();
    }

    @Test
    void deletionRemovesBothRowsInOneTransaction() {
        withinTenant(() -> {
            var ids = seed();
            commands.deleteResult(ids.exam(), ids.result());
            assertThat(results.findById(ids.result())).isEmpty();
            assertThat(submissions.findById(ids.submission())).isEmpty();
        });
    }

    @Test
    void deletingAssignmentRemovesItsPrivateExamAndResults() {
        withinTenant(() -> {
            var ids = seed();
            Long assignmentId = submissions.findById(ids.submission()).orElseThrow().getAssignmentId();

            assignmentCommands.deleteAssignment(assignmentId);

            assertThat(assignments.findById(assignmentId)).isEmpty();
            assertThat(submissions.findById(ids.submission())).isEmpty();
            assertThat(exams.findById(ids.exam())).isEmpty();
            assertThat(results.findById(ids.result())).isEmpty();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM assignment_class_targets WHERE assignment_id = ?",
                    Integer.class, assignmentId)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM question_results WHERE id = ?",
                    Integer.class, ids.question())).isZero();
        });
    }

    @Test
    void failedPrivateExamDeletionRollsBackAssignmentDeletion() {
        withinTenant(() -> {
            var ids = seed();
            Long assignmentId = submissions.findById(ids.submission()).orElseThrow().getAssignmentId();
            transactions.executeWithoutResult(status -> jdbc.update(
                    "UPDATE exams SET source = 'EXAM_MANAGEMENT' WHERE id = ?", ids.exam()));

            assertThatThrownBy(() -> assignmentCommands.deleteAssignment(assignmentId))
                    .isInstanceOf(com.lumie.common.exception.BusinessException.class);

            assertThat(assignments.findById(assignmentId)).isPresent();
            assertThat(submissions.findById(ids.submission())).isPresent();
            assertThat(exams.findById(ids.exam())).isPresent();
            assertThat(results.findById(ids.result())).isPresent();
        });
    }

    @Test
    void rollbackRestoresResultAndSubmissionTogether() {
        withinTenant(() -> {
            var ids = seed();
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                commands.deleteResult(ids.exam(), ids.result());
                throw new IllegalStateException("Simulated failure after result deletion");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(results.findById(ids.result())).isPresent();
            assertThat(submissions.findById(ids.submission())).isPresent();
        });
    }

    @Test
    void answerCorrectionPersistsBothResultAndSubmission() {
        withinTenant(() -> {
            var ids = seed();
            commands.updateQuestionAnswer(ids.question(), new UpdateQuestionAnswerRequest("2"));
            var submission = submissions.findById(ids.submission()).orElseThrow();
            assertThat(submission.getScore()).isEqualTo(100);
            assertThat(submission.getAnswers()).containsEntry("1", "2");
            assertThat(results.findById(ids.result()).orElseThrow().getTotalScore()).isEqualTo(100);
        });
    }

    @Test
    void deletingLastTargetClassClosesAssignmentButPreservesSubmission() {
        withinTenant(() -> {
            var ids = seed();
            Long assignmentId = submissions.findById(ids.submission()).orElseThrow().getAssignmentId();
            Long classId = jdbc.queryForObject(
                    "SELECT class_id FROM assignment_class_targets WHERE assignment_id = ?",
                    Long.class, assignmentId);

            transactions.executeWithoutResult(status -> jdbc.update("DELETE FROM classes WHERE id = ?", classId));

            var assignment = assignments.findById(assignmentId).orElseThrow();
            assertThat(assignment.getStatus()).isEqualTo(AssignmentStatus.CLOSED);
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM assignment_class_targets WHERE assignment_id = ?",
                    Integer.class, assignmentId)).isZero();
            assertThat(submissions.findById(ids.submission())).isPresent();
        });
    }

    @Test
    void assignmentUsesConfirmedFormAndOnlyExposesMarkableAnswers() {
        Long tenantId = jdbc.queryForObject("""
                INSERT INTO tenants (slug, name, status, plan_id)
                VALUES ('assignment-test', '숙제 OMR 테스트', 'ACTIVE', 'BASIC') RETURNING id
                """, Long.class);
        TenantContextHolder.withinContext("assignment-test", tenantId, () -> {
            var columns = java.util.List.of(1, 2, 3, 4, 5, 6, 7, 8);
            var cells = new java.util.ArrayList<OmrTemplateCell>();
            for (int column : columns) {
                for (int digit = 0; digit <= 9; digit++) {
                    cells.add(new OmrTemplateCell("PHONE", column * 10, digit, null,
                            String.valueOf(digit), column, null));
                }
            }
            cells.add(new OmrTemplateCell("OBJECTIVE", 20, 50, 1, "2", null, null));
            cells.add(new OmrTemplateCell("OBJECTIVE", 30, 50, 1, "1", null, null));
            cells.add(new OmrTemplateCell("NUMERIC", 30, 60, 2, "0", null, "ones"));
            cells.add(new OmrTemplateCell("NUMERIC", 30, 70, 2, "5", null, "ones"));
            var document = new OmrTemplateDocument(100, 100, cells, columns, null, null, java.util.List.of(
                    new CornerMark(5, 5, 4, 4), new CornerMark(95, 5, 4, 4),
                    new CornerMark(95, 95, 4, 4), new CornerMark(5, 95, 4, 4)));
            Long formId = transactions.execute(status -> {
                var form = OmrTemplateRegistration.createLibraryForm("숙제용 양식");
                String digest = "a".repeat(64);
                long generation = form.beginAnalysis("original", digest);
                form.completeAnalysis(generation, digest, document);
                form.confirm(columns);
                return forms.save(form).getId();
            });
            var request = new ExamService.CreateExamData("사진 숙제", "GRADED", "ABSOLUTE", "NINE_GRADE", 2,
                    Map.of("1", "2", "2", "0"), Map.of("1", 2, "2", 3), Map.of("1", "듣기", "2", "단답형"),
                    null, formId);
            var id = examApi.createExamForAssignment("assignment-test", request);
            var inputs = examApi.assignmentOmrInput("assignment-test", id, 2);
            assertThat(inputs).hasSize(2);
            assertThat(inputs.getFirst().choices()).containsExactly("1", "2");
            assertThat(inputs.getLast().digitOptions()).containsExactly(java.util.List.of("0", "5"));
            gradingForms.validateAssignmentAnswers(id, 2, Map.of("1", "1", "2", "0"));
            assertThatThrownBy(() -> gradingForms.validateAssignmentAnswers(id, 2, Map.of("1", "1", "2", "6")))
                    .isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> gradingForms.validateAssignmentAnswers(id, 2, Map.of("1", "1")))
                    .isInstanceOf(BusinessException.class);
            assertThat(forms.existsBySourceFormId(formId)).isTrue();
            examApi.deleteExamForAssignment("assignment-test", id);
            assertThat(forms.existsBySourceFormId(formId)).isFalse();
        });
    }

    private Ids seed() {
        return transactions.execute(status -> {
            Long classId = jdbc.queryForObject(
                    "INSERT INTO classes (name, tenant_id) VALUES ('과제 테스트 반', 1) RETURNING id", Long.class);
            var exam = exams.save(Exam.createForAssignment("과제", ExamCategory.GRADED,
                    GradingType.ABSOLUTE, GradeScale.NINE_GRADE, 1, Map.of("1", "2"),
                    Map.of("1", 100), Map.of("1", "객관식"), null));
            var result = ExamResult.create(exam, null, 0);
            result.addQuestionResult(QuestionResult.create(1, "1", "2", 100));
            result = results.saveAndFlush(result);
            var assignment = assignments.save(Assignment.create(Instant.now().plusSeconds(3600), 100, null,
                    AssignmentStatus.ACTIVE, SubmissionMode.EXAM_MANUAL, EvaluationMode.EXAM_AUTO, exam.getId(),
                    true, true, false, true, false));
            entityManager.flush();
            jdbc.update("INSERT INTO assignment_class_targets (assignment_id, class_id, tenant_id) VALUES (?, ?, 1)",
                    assignment.getId(), classId);
            var submission = AssignmentSubmission.create(assignment.getId(), null);
            submission.submitExam(Map.of("1", "1"), result.getId(), 0);
            submission = submissions.save(submission);
            entityManager.flush();
            return new Ids(exam.getId(), result.getId(), submission.getId(), result.getQuestionResults().get(0).getId());
        });
    }

    @Test
    @DisplayName("ATDD-US1-001:example-006 exam result lookup")
    void gradeSettingsUseTheSameCohortInAssignmentAndDashboard() {
        withinTenant(() -> {
            var ids = seed();
            transactions.executeWithoutResult(status -> {
                var exam = exams.findById(ids.exam()).orElseThrow();
                for (int score = 10; score <= 90; score += 10) {
                    results.save(ExamResult.create(exam, null, score));
                }
            });
            assertGrade(ids, GradingType.RELATIVE, GradeScale.FIVE_GRADE, 5);
            assertGrade(ids, GradingType.RELATIVE, GradeScale.NINE_GRADE, 8);
            assertGrade(ids, GradingType.ABSOLUTE, GradeScale.NINE_GRADE, 9);
        });
    }

    private void assertGrade(Ids ids, GradingType type, GradeScale scale, int expected) {
        examCommands.updateExam(ids.exam(), new UpdateExamRequest(null, null, type, scale,
                null, null, null, null, null));
        var current = examApi.getResultsForAssignment("assignment-test", ids.exam()).get(ids.result());
        assertThat(current.grade()).isEqualTo(expected);
        assertThat(current.passed()).isNull();
        var dashboardGrade = grades.getStudentGrades(ids.exam(), PageQuery.unpaged(java.util.List.of())).items().stream()
                .filter(row -> row.resultId().equals(ids.result())).findFirst().orElseThrow();
        assertThat(dashboardGrade.grade()).isEqualTo(expected);
        assertThat(statistics.getExamStatistics(ids.exam()).gradeDistribution())
                .anySatisfy(bucket -> assertThat(bucket.grade()).isEqualTo(expected));
    }

    private void withinTenant(Runnable action) {
        TenantContextHolder.withinContext("assignment-test", 1L, action);
    }

    private record Ids(Long exam, Long result, Long submission, Long question) {}
}
