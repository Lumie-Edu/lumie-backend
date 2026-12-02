package com.lumie.exam.adapter.out.persistence;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.adapter.in.internal.ExamChatbotServiceAdapter;
import com.lumie.exam.api.ExamChatbotService.*;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.application.service.ChatbotExamDetailsQueryService;
import com.lumie.exam.application.service.GradeCalculator;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.ExamSource;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import com.lumie.exam.domain.vo.JobStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExamChatbotDetailsBoundaryTest {
    private final ExamChatbotJpaRepository repository = mock(ExamChatbotJpaRepository.class);
    private final ExamResultPersistencePort results = mock(ExamResultPersistencePort.class);
    private final ExamChatbotServiceAdapter api = new ExamChatbotServiceAdapter(new ChatbotExamDetailsQueryService(
            new ExamChatbotDetailsPersistenceAdapter(repository, results), new GradeCalculator()));

    @BeforeEach
    void setTenant() {
        TenantContextHolder.setTenant("exam-test");
        TenantContextHolder.setTenantId(7L);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void retainsPurposeAndDeletedStudentSeparatelyFromUnlinkedIdentity() {
        var byName = mock(ExamChatbotJpaRepository.ExamColumns.class);
        when(byName.getId()).thenReturn(9L);
        when(byName.getName()).thenReturn("기말고사");
        when(byName.getSource()).thenReturn("EXAM_MANAGEMENT");
        when(repository.findPurposeExams("기말고사", "EXAM_MANAGEMENT")).thenReturn(List.of(byName));
        var byId = mock(ExamChatbotJpaRepository.PurposeColumns.class);
        when(byId.getId()).thenReturn(9L);
        when(byId.getName()).thenReturn("기말고사");
        when(byId.getSource()).thenReturn(ExamSource.EXAM_MANAGEMENT);
        when(repository.purposeExam(9L, ExamSource.EXAM_MANAGEMENT)).thenReturn(Optional.of(byId));

        var expected = new ExamReference(9L, "기말고사", ExamPurpose.EXAM_MANAGEMENT);
        assertThat(api.findPurposeExams(" 기말고사 ", ExamPurpose.EXAM_MANAGEMENT)).containsExactly(expected);
        assertThat(api.purposeExam(9L, ExamPurpose.EXAM_MANAGEMENT)).contains(expected);
        assertThat(api.purposeExam(9L, ExamPurpose.ASSIGNMENT)).isEmpty();
        var unlinked = mock(ExamChatbotJpaRepository.UnlinkedResultColumns.class);
        when(unlinked.getPhone()).thenReturn("01000000000");
        when(unlinked.getStudentDeleted()).thenReturn(true);
        when(repository.unlinkedResultIdentities(9L, 10)).thenReturn(List.of(unlinked));
        assertThat(api.unlinkedResultIdentities(9L, 10))
                .containsExactly(new UnlinkedResultIdentity("01000000000", true));
    }

    @Test
    void projectsAggregatesAndKeepsOfficialResultLinkedToTheExactStudent() {
        when(repository.officialLinkedScore(9L, 21L, 31L)).thenReturn(Optional.of(80));
        assertThat(api.officialLinkedScore(9L, 21L, 31L)).contains(80);
        assertThat(api.officialLinkedScore(9L, 22L, 31L)).isEmpty();

        var average = mock(ExamChatbotJpaRepository.OfficialAverageColumns.class);
        when(average.getResultCount()).thenReturn(5L);
        when(average.getAverageScore()).thenReturn(new BigDecimal("81.5"));
        when(repository.officialAverage(9L)).thenReturn(average);
        assertThat(api.officialAverage(9L)).isEqualTo(new OfficialAverage(5, new BigDecimal("81.5")));

        var settings = mock(ExamChatbotJpaRepository.PassColumns.class);
        when(settings.getCategory()).thenReturn(ExamCategory.PASS_FAIL);
        when(settings.getPassScore()).thenReturn(80);
        when(repository.passSettings(9L)).thenReturn(Optional.of(settings));
        var counts = mock(ExamChatbotJpaRepository.PassRateColumns.class);
        when(counts.getPassingCount()).thenReturn(4L);
        when(counts.getResultCount()).thenReturn(5L);
        when(repository.passRateCounts(9L, 80)).thenReturn(counts);
        when(repository.exactScoreCount(9L, 80)).thenReturn(2L);
        assertThat(api.officialPassRate(9L)).contains(new PassRateSummary(PassRateOutcome.AVAILABLE, 5, 4));
        assertThat(api.passStatus(9L, 80)).contains(new PassStatus(PassOutcome.PASSED, 80, 80, 2));
    }

    @Test
    void keepsScoreAndClassPopulationsDistinct() {
        var settings = mock(ExamChatbotJpaRepository.GradingColumns.class);
        when(settings.getCategory()).thenReturn(ExamCategory.GRADED);
        when(settings.getMode()).thenReturn(GradingType.RELATIVE);
        when(settings.getScale()).thenReturn(GradeScale.NINE_GRADE);
        when(repository.gradingSettings(9L)).thenReturn(Optional.of(settings));
        when(repository.maximumScore(9L)).thenReturn(100);
        assertThat(api.gradeProjection(9L, null, null, null, 99).orElseThrow().outcome())
                .isEqualTo(GradeOutcome.MAXIMUM_MISMATCH);
        assertThat(api.gradeProjection(9L, null, null, null, null).orElseThrow().rows()).isEmpty();

        var grouped = mock(ExamChatbotJpaRepository.ScoreCountColumns.class);
        when(grouped.getScore()).thenReturn(80);
        when(grouped.getScoreCount()).thenReturn(4L);
        when(grouped.getTotal()).thenReturn(4L);
        when(repository.scoreDistribution(9L, 101)).thenReturn(List.of(grouped));
        assertThat(api.gradeProjection(9L, null, null, null, null).orElseThrow().rows())
                .containsExactly(new GradeRow(80, 1, 4));

        var percentile = mock(ExamChatbotJpaRepository.ScoreRankColumns.class);
        when(percentile.getTotal()).thenReturn(100L);
        when(percentile.getHigher()).thenReturn(20L);
        when(percentile.getEqual()).thenReturn(4L);
        when(repository.scoreRank(9L, 80)).thenReturn(percentile);
        assertThat(api.gradeProjection(9L, null, null, 80, null).orElseThrow().rows())
                .containsExactly(new GradeRow(80, 3, 4));

        var cohort = mock(ExamChatbotJpaRepository.RankedClassScoreColumns.class);
        when(cohort.getScore()).thenReturn(80);
        when(cohort.getClassCount()).thenReturn(1L);
        when(cohort.getTotal()).thenReturn(100L);
        when(cohort.getHigher()).thenReturn(20L);
        when(repository.rankedClassScores(9L, List.of(21L), 101)).thenReturn(List.of(cohort));
        assertThat(api.classRelativeGradeProjection(9L, 9, List.of(21L)).orElseThrow().rows())
                .containsExactly(new GradeRow(80, 3, 1));
    }

    @Test
    void projectsSavedOmrCountSeparatelyFromCompletedUploadsAndReportAvailability() {
        assertThat(api.omrJobExists(42L)).isFalse();
        assertThat(api.omrStatus(42L)).isEmpty();
        assertThat(api.reportJobExists(43L)).isFalse();
        assertThat(api.reportArchive(43L)).isEmpty();
        verifyNoInteractions(results);

        var uploads = mock(ExamChatbotJpaRepository.OmrColumns.class);
        when(uploads.getJobId()).thenReturn(42L);
        when(uploads.getState()).thenReturn(JobStatus.PROCESSING);
        when(uploads.getTotal()).thenReturn(15);
        when(uploads.getProcessed()).thenReturn(10);
        when(uploads.getSucceeded()).thenReturn(8);
        when(uploads.getFailed()).thenReturn(2);
        when(repository.omrJobExists(42L)).thenReturn(true);
        when(repository.omrStatus(42L)).thenReturn(Optional.of(uploads));
        when(results.countOfficializedByJobId(42L)).thenReturn(6);
        assertThat(api.omrJobExists(42L)).isTrue();
        assertThat(api.omrStatus(42L)).contains(new OmrStatus(42, JobState.PROCESSING, 15, 10, 8, 2, 6));

        var expiry = Instant.parse("2026-12-01T08:00:00Z");
        var archive = mock(ExamChatbotJpaRepository.ReportColumns.class);
        when(archive.getJobId()).thenReturn(43L);
        when(archive.getExamId()).thenReturn(9L);
        when(archive.getState()).thenReturn(JobStatus.COMPLETED);
        when(archive.getArchiveStored()).thenReturn(true);
        when(archive.getExpiresAt()).thenReturn(expiry);
        when(repository.reportJobExists(43L)).thenReturn(true);
        when(repository.reportArchive(43L)).thenReturn(Optional.of(archive));
        assertThat(api.reportJobExists(43L)).isTrue();
        var saved = api.reportArchive(43L).orElseThrow();
        assertThat(saved.examId()).isEqualTo(9L);
        assertThat(saved.availableAt(expiry.minusSeconds(1))).isTrue();
        assertThat(saved.availableAt(expiry)).isFalse();
    }
}
