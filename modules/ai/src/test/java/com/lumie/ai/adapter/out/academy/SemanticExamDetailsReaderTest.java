package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.application.service.SemanticReferenceResolver;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamChatbotService.*;
import com.lumie.exam.api.ExamService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticExamDetailsReaderTest {
    private final ExamService exams = mock(ExamService.class);
    private final ExamChatbotService details = mock(ExamChatbotService.class);
    private final SemanticExamDetailsReader reader = new SemanticExamDetailsReader(exams, details, new SemanticReferenceResolver());
    private final AccessScope owner = new AccessScope(7, 11, "OWNER", List.of(), List.of(), true);
    private final SemanticQuery.Target exam = new SemanticQuery.Target("진단평가", false);
    private final SemanticConversationState empty = SemanticConversationState.empty(0);

    @BeforeEach
    void tenant() {
        TenantContextHolder.setTenant("test");
        TenantContextHolder.setTenantId(7L);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void examPurposeDistinguishesOfficialExamManagementFromAssignmentExams() {
        for (var type : ExamPurpose.values()) {
            var found = new ExamReference(21, "진단평가", type);
            when(details.findPurposeExams("진단평가", type)).thenReturn(List.of(found));
            when(details.purposeExam(21, type)).thenReturn(Optional.of(found));
            var query = new SemanticQuery.PurposeExam(exam, SemanticQuery.ExamPurpose.valueOf(type.name()));
            assertThat(text(query)).contains(type == ExamPurpose.ASSIGNMENT ? "과제용 시험" : "시험 관리 목록에 등록");
        }
    }

    @Test
    void reportsAllOfficialPassOutcomesWithoutInferringAMissingThreshold() {
        officialExam();
        var query = new SemanticQuery.ExamPassStatus(exam, 80);
        for (var outcome : PassOutcome.values()) {
            when(details.passStatus(21, 80)).thenReturn(Optional.of(new PassStatus(outcome, 80,
                    outcome == PassOutcome.NO_RECORDED_THRESHOLD ? null : 70, 2)));
            assertThat(text(query)).contains(switch (outcome) {
                case PASSED -> " · 합격 (2명)";
                case FAILED -> " · 불합격 (2명)";
                case NO_MATCH -> "결과를 확인할 수 없습니다";
                case NO_RECORDED_THRESHOLD -> "저장된 합격 기준이 없어";
                case NOT_PASS_FAIL -> "합격·불합격 시험 유형이 아닙니다";
            });
        }
        assertThat(reader.prepare(new SemanticQuery.ExamPassStatus(exam, null), 0, owner, empty).resolution())
                .isEqualTo(Resolution.MISSING);
        when(details.passStatus(21, 80)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> text(query)).isInstanceOf(AiException.class);
    }

    @Test
    void gradeAnswerExplainsTheModeMissingScoresAndTheRecordedMaximum() {
        officialExam();
        var query = new SemanticQuery.ExamGradeProjection(exam, null, null, null, null);
        when(details.gradeProjection(21, null, null, null, null)).thenReturn(
                Optional.of(new GradeProjection(GradeOutcome.NOT_GRADED, null, null, null, null, false, false, List.of())),
                Optional.of(new GradeProjection(GradeOutcome.MAXIMUM_MISMATCH, GradeMode.ABSOLUTE, 9, 100, null, false, false, List.of())),
                Optional.of(new GradeProjection(GradeOutcome.AVAILABLE, GradeMode.ABSOLUTE, 9, null, null, false, false, List.of())),
                Optional.of(new GradeProjection(GradeOutcome.AVAILABLE, GradeMode.RELATIVE, 5, 100, null, true, true,
                        List.of(new GradeRow(80, 2, 3)))),
                Optional.of(new GradeProjection(GradeOutcome.AVAILABLE, GradeMode.ABSOLUTE, 9, null, 90, false, false,
                        List.of(new GradeRow(80, 2, 3)))));
        assertThat(text(query)).contains("등급을 산출하는 시험 유형이 아닙니다");
        assertThat(text(query)).contains("등록된 만점은 100점");
        assertThat(text(query)).contains("해당 공식 성적이 없습니다");
        assertThat(text(query)).contains("상대5등급", "저장된 설정 유지", "일부 점수만");
        assertThat(text(query)).contains("절대9등급", "1등급 하한은 90점");
    }

    @Test
    void omrAndReportJobsRetainTheirDistinctIdentifiersAndReadiness() {
        var omr = new SemanticQuery.OmrJobStatus(new SemanticQuery.Target("j42", false));
        when(details.omrJobExists(42)).thenReturn(true);
        for (var state : JobState.values()) {
            when(details.omrStatus(42)).thenReturn(Optional.of(new OmrStatus(42, state, 8, 7, 6, 1, 5)));
            assertThat(text(omr)).contains("J42", "저장된 공식 성적 5건", switch (state) {
                case PENDING -> "채점 대기";
                case PROCESSING -> "채점 진행 중";
                case COMPLETED -> "채점 완료";
                case FAILED -> "0점으로 판정할 수 없습니다";
            });
        }
        var download = new SemanticQuery.ReportDownload(new SemanticQuery.Target("RJ42", false));
        when(details.reportJobExists(42)).thenReturn(true);
        when(details.reportArchive(42)).thenReturn(
                Optional.of(new ReportArchive(42, 21, JobState.PENDING, false, null)),
                Optional.of(new ReportArchive(42, 21, JobState.COMPLETED, true, Instant.EPOCH)),
                Optional.of(new ReportArchive(42, 21, JobState.COMPLETED, true, Instant.now().plusSeconds(180))));
        assertThat(text(download)).contains("완료 파일이 없습니다");
        assertThat(text(download)).contains("다운로드 기간이 지났습니다");
        assertThat(text(download)).contains("/api/v1/exams/21/reports/jobs/42/download");

        for (String reference : List.of("J", "J0", "J42a", "J9223372036854775808", "J12345678901234567890")) {
            assertThat(reader.prepare(new SemanticQuery.OmrJobStatus(new SemanticQuery.Target(reference, false)), 0,
                    owner, empty).resolution()).isEqualTo(Resolution.NOT_FOUND);
        }
        assertThat(reader.prepare(new SemanticQuery.OmrJobStatus(new SemanticQuery.Target("43", false)), 0,
                owner, empty).resolution()).isEqualTo(Resolution.NOT_FOUND);
    }

    @Test
    void unsupportedAndInstructorRequestsCannotReadAcademyWideDetails() {
        var instructor = new AccessScope(7, 12, "INSTRUCTOR", List.of(3L), List.of(4L), true);
        var query = new SemanticQuery.ExamPassStatus(exam, 80);
        assertThat(reader.prepare(query, 0, instructor, empty).resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(reader.authorizeReference(query, new CanonicalReference(Kind.EXAM, 21), instructor)).isFalse();
        assertThat(reader.authorizeReference(query, new CanonicalReference(Kind.REPORT_JOB, 21), owner)).isFalse();
        assertThat(reader.authorizeCanonical(query, "unrelated", List.of(), owner)).isFalse();
        assertThatThrownBy(() -> reader.prepare(new SemanticQuery.ActiveCount(true), 0, owner, empty))
                .isInstanceOf(AiException.class);
        verifyNoInteractions(exams, details);

        assertThat(text(new SemanticQuery.OmrDuplicatePolicy())).contains("공식 성적 한 건");
        assertThat(text(new SemanticQuery.OmrIdentityLinkPolicy())).contains("번호가 정확히 일치");
    }

    @Test
    void missingScoreAndVanishedReportAreDistinctFromEmptyOfficialResults() {
        var pass = new SemanticQuery.ExamPassStatus(exam, null);
        var needsScore = reader.prepare(pass, 0, owner, empty);
        assertThat(needsScore.resolution()).isEqualTo(Resolution.MISSING);
        assertThat(needsScore.resources()).isEmpty();
        verifyNoInteractions(exams, details);

        var download = new SemanticQuery.ReportDownload(new SemanticQuery.Target("RJ42", false));
        assertThat(reader.prepare(download, 0, owner, empty).resolution()).isEqualTo(Resolution.NOT_FOUND);
        when(details.reportJobExists(42L)).thenReturn(true);
        var found = reader.prepare(download, 0, owner, empty);
        assertThat(found.resolution()).isEqualTo(Resolution.READY);
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, download, found.resources(), found.population(), owner.stamp());
        assertThatThrownBy(() -> reader.read(plan, owner)).isInstanceOf(AiException.class);
        when(details.reportJobExists(42L)).thenReturn(false);
        assertThatThrownBy(() -> reader.read(plan, owner)).isInstanceOf(AiException.class);
    }

    @Test
    void unspecifiedGradeModeUsesTheExamSettingsAndPreservesMissingProjection() {
        var query = new SemanticQuery.ExamGradeProjection(exam, null, null, null, null);
        officialExam();
        var material = reader.prepare(query, 0, owner, empty);
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, material.resources(), material.population(), owner.stamp());
        assertThatThrownBy(() -> reader.read(plan, owner)).isInstanceOf(AiException.class);
        when(details.gradeProjection(21L, null, null, null, null)).thenReturn(Optional.of(
                new GradeProjection(GradeOutcome.AVAILABLE, GradeMode.ABSOLUTE, 9, null, null,
                        false, false, List.of(new GradeRow(80, 2, 1)))));
        assertThat(reader.render(reader.read(plan, owner))).contains("절대9등급", "80점");
    }

    private void officialExam() {
        var row = new ExamService.ChatbotExamDescriptor(21L, "진단평가", "GRADED", "2026-11-28");
        when(exams.findExactChatbotExams("test", "진단평가", null))
                .thenReturn(new ExamService.ChatbotExamMatches(List.of(row), 1));
        when(exams.getChatbotExam("test", 21L, null)).thenReturn(Optional.of(row));
    }

    private String text(SemanticQuery query) {
        var material = reader.prepare(query, 0, owner, empty);
        assertThat(material.resolution()).isEqualTo(Resolution.READY);
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, material.resources(), material.population(), owner.stamp());
        var result = reader.read(plan, owner);
        assertThat(result.values()).isInstanceOf(reader.valueType(query));
        return reader.render(result);
    }
}
