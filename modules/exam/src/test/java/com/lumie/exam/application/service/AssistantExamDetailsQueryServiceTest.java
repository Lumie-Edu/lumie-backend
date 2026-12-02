package com.lumie.exam.application.service;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamAssistantService.ExamPurpose;
import com.lumie.exam.api.ExamAssistantService.GradeMode;
import com.lumie.exam.api.ExamAssistantService.GradeOutcome;
import com.lumie.exam.api.ExamAssistantService.GradeRow;
import com.lumie.exam.api.ExamAssistantService.PassOutcome;
import com.lumie.exam.api.ExamAssistantService.PassRateOutcome;
import com.lumie.exam.api.ExamAssistantService.PassRateSummary;
import com.lumie.exam.api.ExamAssistantService.ScoreCount;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort.GradingSettings;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort.PassSettings;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort.PassRateCounts;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort.RankedClassScore;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort.ScoreDistribution;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort.ScoreRank;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssistantExamDetailsQueryServiceTest {
    private final ExamAssistantDetailsPort port = mock(ExamAssistantDetailsPort.class);
    private final AssistantExamDetailsQueryService service =
            new AssistantExamDetailsQueryService(port, new GradeCalculator());

    @Test
    void absoluteFiveIsAReadOnlyProjectionOverOfficialScores() {
        when(port.gradingSettings(1)).thenReturn(Optional.of(settings(GradingType.ABSOLUTE)));
        when(port.scoreDistribution(1, 101)).thenReturn(new ScoreDistribution(List.of(
                new ScoreCount(100, 1), new ScoreCount(80, 1), new ScoreCount(60, 1)
        ), 3));

        TenantContextHolder.withinContext("exam-only", 42L, () -> {
            var view = service.gradeProjection(1, GradeMode.ABSOLUTE, 5, null, null).orElseThrow();
            assertThat(view.rows()).containsExactly(new GradeRow(100, 1, 1),
                    new GradeRow(80, 2, 1), new GradeRow(60, 3, 1));
            assertThat(view.hypothetical()).isTrue();
            return null;
        });
    }

    @Test
    void relativeNineUsesStrictHigherRankForTiedScores() {
        when(port.gradingSettings(2)).thenReturn(Optional.of(settings(GradingType.RELATIVE)));
        when(port.scoreRank(2, 90)).thenReturn(new ScoreRank(4, 1, 2));

        TenantContextHolder.withinContext("exam-only", 42L, () -> {
            var view = service.gradeProjection(2, GradeMode.RELATIVE, 9, 90, null).orElseThrow();
            assertThat(view.rows()).containsExactly(new GradeRow(90, 4, 2));
            assertThat(view.hypothetical()).isFalse();
            return null;
        });
    }

    @Test
    void currentClassRowsUseTheOfficialExamRankRatherThanRerankingWithinTheClass() {
        var studentIds = List.of(41L, 42L);
        when(port.gradingSettings(2)).thenReturn(Optional.of(settings(GradingType.ABSOLUTE)));
        when(port.rankedClassScores(2, studentIds, 101)).thenReturn(List.of(
                new RankedClassScore(90, 1, 4, 1), new RankedClassScore(70, 1, 4, 2)));

        TenantContextHolder.withinContext("exam-only", 42L, () -> {
            var view = service.classRelativeGradeProjection(2, 5, studentIds).orElseThrow();
            assertThat(view.rows()).containsExactly(new GradeRow(90, 2, 1), new GradeRow(70, 3, 1));
            assertThat(view.hypothetical()).isTrue();
            return null;
        });
    }

    @Test
    void absoluteGradeUsesRawScoreAndVerifiesActualMaximum() {
        when(port.gradingSettings(3)).thenReturn(Optional.of(settings(GradingType.ABSOLUTE)));
        when(port.maximumScore(3)).thenReturn(10);
        when(port.scoreRank(3, 10)).thenReturn(new ScoreRank(1, 0, 1));

        TenantContextHolder.withinContext("exam-only", 42L, () -> {
            var view = service.gradeProjection(3, GradeMode.ABSOLUTE, 9, 10, 10).orElseThrow();
            assertThat(view.rows()).containsExactly(new GradeRow(10, 9, 1));
            assertThat(view.maximumScore()).isEqualTo(10);
            assertThat(view.betterGradeMinimum()).isEqualTo(20);
            assertThat(service.gradeProjection(3, null, null, 10, 100).orElseThrow().outcome())
                    .isEqualTo(GradeOutcome.MAXIMUM_MISMATCH);
            return null;
        });
    }

    @Test
    void passRequiresOfficialScoreAndRecordedThreshold() {
        when(port.passSettings(5)).thenReturn(Optional.of(new PassSettings(ExamCategory.PASS_FAIL, 75)));
        when(port.exactScoreCount(5, 80)).thenReturn(1L);

        TenantContextHolder.withinContext("exam-only", 42L, () -> {
            assertThat(service.passStatus(5, 80).orElseThrow().outcome()).isEqualTo(PassOutcome.PASSED);
            assertThat(service.passStatus(5, 79).orElseThrow().outcome()).isEqualTo(PassOutcome.NO_MATCH);
            return null;
        });
    }

    @Test
    void passRateUsesOnlyOfficialResultCountsAndRequiresARecordedThreshold() {
        when(port.passSettings(5)).thenReturn(Optional.of(new PassSettings(ExamCategory.PASS_FAIL, 75)));
        when(port.passRateCounts(5, 75)).thenReturn(new PassRateCounts(3, 2));
        when(port.passSettings(6)).thenReturn(Optional.of(new PassSettings(ExamCategory.PASS_FAIL, null)));

        TenantContextHolder.withinContext("exam-only", 42L, () -> {
            assertThat(service.officialPassRate(5)).contains(new PassRateSummary(PassRateOutcome.AVAILABLE, 3, 2));
            assertThat(service.officialPassRate(6)).contains(new PassRateSummary(PassRateOutcome.NO_THRESHOLD, 0, 0));
            return null;
        });
    }

    @Test
    void purposeSearchCannotRunWithoutAnAuthenticatedTenantContext() {
        assertThatThrownBy(() -> service.findPurposeExams("과제용 단어시험", ExamPurpose.ASSIGNMENT))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(port);
    }

    private static GradingSettings settings(GradingType mode) {
        return new GradingSettings(ExamCategory.GRADED, mode, GradeScale.NINE_GRADE);
    }
}
