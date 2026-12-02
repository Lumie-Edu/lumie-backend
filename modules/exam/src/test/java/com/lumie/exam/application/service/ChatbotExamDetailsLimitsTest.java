package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamChatbotService.*;
import com.lumie.exam.application.port.out.ExamChatbotDetailsPort;
import com.lumie.exam.application.port.out.ExamChatbotDetailsPort.*;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatbotExamDetailsLimitsTest {
    private final ExamChatbotDetailsPort port = mock(ExamChatbotDetailsPort.class);
    private final ChatbotExamDetailsQueryService service =
            new ChatbotExamDetailsQueryService(port, new GradeCalculator());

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
    void rejectsInvalidInputsBeforeReadingExamData() {
        assertThatThrownBy(() -> service.findPurposeExams(null, ExamPurpose.ASSIGNMENT))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.findPurposeExams(" ", ExamPurpose.ASSIGNMENT))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.findPurposeExams("x".repeat(201), ExamPurpose.ASSIGNMENT))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.findPurposeExams("exam", null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.purposeExam(9L, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.unlinkedResultIdentities(0L, 1)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.unlinkedResultIdentities(9L, 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.unlinkedResultIdentities(9L, 1002)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.gradeProjection(9L, null, 6, 1, 100)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.gradeProjection(9L, null, 5, -1, 100)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.gradeProjection(9L, null, 9, null, 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.classRelativeGradeProjection(0L, 9, List.of())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.classRelativeGradeProjection(9L, 8, List.of())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.passStatus(9L, -1)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(port);
    }

    @Test
    void distinguishesMissingThresholdNoResultsAndPassOutcomes() {
        when(port.passSettings(9L)).thenReturn(Optional.of(new PassSettings(ExamCategory.GRADED, null)));
        assertThat(service.officialPassRate(9L)).contains(new PassRateSummary(PassRateOutcome.NOT_PASS_FAIL, 0, 0));
        assertThat(service.passStatus(9L, 80)).contains(new PassStatus(PassOutcome.NOT_PASS_FAIL, 80, null, 0));

        when(port.passSettings(9L)).thenReturn(Optional.of(new PassSettings(ExamCategory.PASS_FAIL, null)));
        when(port.exactScoreCount(9L, 80)).thenReturn(2L);
        assertThat(service.officialPassRate(9L)).contains(new PassRateSummary(PassRateOutcome.NO_THRESHOLD, 0, 0));
        assertThat(service.passStatus(9L, 80)).contains(new PassStatus(PassOutcome.NO_RECORDED_THRESHOLD, 80, null, 2));

        when(port.passSettings(9L)).thenReturn(Optional.of(new PassSettings(ExamCategory.PASS_FAIL, 80)));
        when(port.passRateCounts(9L, 80)).thenReturn(new PassRateCounts(0, 0), new PassRateCounts(5, 4));
        when(port.exactScoreCount(9L, 79)).thenReturn(1L);
        assertThat(service.officialPassRate(9L)).contains(new PassRateSummary(PassRateOutcome.NO_RESULTS, 0, 0));
        assertThat(service.officialPassRate(9L)).contains(new PassRateSummary(PassRateOutcome.AVAILABLE, 5, 4));
        assertThat(service.passStatus(9L, 90)).contains(new PassStatus(PassOutcome.NO_MATCH, 90, 80, 0));
        assertThat(service.passStatus(9L, 80)).contains(new PassStatus(PassOutcome.PASSED, 80, 80, 2));
        assertThat(service.passStatus(9L, 79)).contains(new PassStatus(PassOutcome.FAILED, 79, 80, 1));
    }

    @Test
    void reportsOfficialGradeSettingsAndMaximumMismatch() {
        when(port.gradingSettings(9L)).thenReturn(Optional.of(
                new GradingSettings(ExamCategory.PASS_FAIL, null, null)));
        assertThat(service.gradeProjection(9L, null, null, null, null).orElseThrow().outcome())
                .isEqualTo(GradeOutcome.NOT_GRADED);
        assertThat(service.classRelativeGradeProjection(9L, 9, List.of()).orElseThrow().outcome())
                .isEqualTo(GradeOutcome.NOT_GRADED);

        when(port.gradingSettings(9L)).thenReturn(Optional.of(
                new GradingSettings(ExamCategory.GRADED, GradingType.ABSOLUTE, GradeScale.FIVE_GRADE)));
        when(port.maximumScore(9L)).thenReturn(100);
        when(port.scoreRank(9L, 80)).thenReturn(new ScoreRank(10, 2, 3));
        when(port.scoreRank(9L, 79)).thenReturn(new ScoreRank(10, 5, 0));
        when(port.scoreRank(9L, 100)).thenReturn(new ScoreRank(10, 0, 1));
        assertThat(service.gradeProjection(9L, GradeMode.RELATIVE, 9, null, 90))
                .contains(new GradeProjection(GradeOutcome.MAXIMUM_MISMATCH, GradeMode.RELATIVE, 9, 100,
                        null, true, false, List.of()));
        var recorded = service.gradeProjection(9L, null, null, 80, 100).orElseThrow();
        assertThat(recorded.hypothetical()).isFalse();
        assertThat(recorded.betterGradeMinimum()).isGreaterThan(80);
        assertThat(recorded.rows()).singleElement().satisfies(row -> assertThat(row.resultCount()).isEqualTo(3));
        assertThat(service.gradeProjection(9L, GradeMode.ABSOLUTE, 5, 79, null).orElseThrow().rows()).isEmpty();
        assertThat(service.gradeProjection(9L, GradeMode.ABSOLUTE, 9, 100, null).orElseThrow().betterGradeMinimum())
                .isNull();
    }

    @Test
    void ranksWithinTheOfficialPopulationAndCapsReturnedRows() {
        when(port.gradingSettings(9L)).thenReturn(Optional.of(
                new GradingSettings(ExamCategory.GRADED, GradingType.RELATIVE, GradeScale.NINE_GRADE)));
        var distribution = IntStream.rangeClosed(0, 100).mapToObj(i -> new ScoreCount(100 - i, 1)).toList();
        when(port.scoreDistribution(9L, 101)).thenReturn(new ScoreDistribution(distribution, 101));
        var all = service.gradeProjection(9L, null, null, null, null).orElseThrow();
        assertThat(all.rows()).hasSize(100);
        assertThat(all.rows().getFirst()).isEqualTo(new GradeRow(100, 1, 1));
        assertThat(all.truncated()).isTrue();

        assertThat(service.classRelativeGradeProjection(9L, 9, List.of()))
                .contains(new GradeProjection(GradeOutcome.AVAILABLE, GradeMode.RELATIVE, 9, null, null,
                        false, false, List.of()));
        when(port.rankedClassScores(9L, List.of(21L, 22L), 101))
                .thenReturn(List.of(new RankedClassScore(80, 2, 100, 30)));
        var cohort = service.classRelativeGradeProjection(9L, 5, List.of(21L, 22L)).orElseThrow();
        assertThat(cohort.hypothetical()).isTrue();
        assertThat(cohort.rows()).containsExactly(new GradeRow(80, 2, 2));
    }
}
