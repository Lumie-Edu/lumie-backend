package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;

import com.lumie.ai.application.dto.response.SemanticExecution.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SemanticAggregateValueContractTest {
    @ParameterizedTest @ValueSource(longs={-1,Long.MIN_VALUE})
    void negativePopulationCountsCannotBecomeFacts(long count) {
        assertThatThrownBy(() -> new Count(count)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void aZeroPopulationIsAValidCountRatherThanAReadFailure() {
        assertThat(new Count(0).count()).isZero();
    }

    @ParameterizedTest @ValueSource(strings={"negative","empty_with_average","nonempty_without_average","nan","positive_infinity","negative_infinity","wrong_band_total","empty_with_bands"})
    void examFactsRequireAConsistentPopulationAndFiniteOrAbsentAverage(String invalid) {
        long count=invalid.equals("negative")?-1:invalid.startsWith("empty_")?0:1;
        Double average=switch(invalid) {
            case "nonempty_without_average","empty_with_bands" -> null;
            case "nan" -> Double.NaN;
            case "positive_infinity" -> Double.POSITIVE_INFINITY;
            case "negative_infinity" -> Double.NEGATIVE_INFINITY;
            default -> 80.0;
        };
        var bands=invalid.equals("wrong_band_total")?List.<ScoreBand>of():List.of(new ScoreBand("official",1,100));
        assertThatThrownBy(() -> new ExamStats(count,average,bands)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void noExamResultsKeepTheAverageAbsent() {
        var stats=new ExamStats(0,null,List.of());
        assertThat(stats.resultCount()).isZero();assertThat(stats.averageScore()).isNull();assertThat(stats.scoreBands()).isEmpty();
    }

    @ParameterizedTest @ValueSource(doubles={0.0,100.0})
    void validScoreEndpointsArePreserved(double average) {
        assertThat(new ExamStats(1,average,List.of(new ScoreBand("official",1,100))).averageScore()).isEqualTo(average);
    }

    @Test void officialRoundedBandPercentagesAndTheirPopulationRemainUnchanged() {
        var source=new ArrayList<>(List.of(new ScoreBand("60-69",1,33.3),new ScoreBand("80-89",1,33.3),new ScoreBand("90-100",1,33.3)));
        var stats=new ExamStats(3,80.0,source);source.clear();
        assertThat(stats.scoreBands()).hasSize(3).extracting(ScoreBand::percentage).containsExactly(33.3,33.3,33.3);
        assertThat(stats.scoreBands().stream().mapToLong(ScoreBand::count).sum()).isEqualTo(3);
        assertThatThrownBy(() -> stats.scoreBands().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest @ValueSource(strings={"negative_recipients","negative_submitted","over_submitted","empty_with_percentage","nonempty_without_percentage",
            "nan","positive_infinity","negative_infinity","wrong_percentage","too_many_unsubmitted"})
    void submissionFactsCannotContradictTheirFrozenRecipientPopulation(String invalid) {
        long recipients=invalid.equals("negative_recipients")?-1:invalid.equals("empty_with_percentage")?0:4;
        long submitted=invalid.equals("negative_submitted")?-1:invalid.equals("over_submitted")?5:invalid.equals("empty_with_percentage")?0:3;
        Double percentage=switch(invalid) {
            case "nonempty_without_percentage" -> null;
            case "nan" -> Double.NaN;
            case "positive_infinity" -> Double.POSITIVE_INFINITY;
            case "negative_infinity" -> Double.NEGATIVE_INFINITY;
            case "wrong_percentage" -> 50.0;
            case "empty_with_percentage" -> 0.0;
            default -> 75.0;
        };
        var unsubmitted=invalid.equals("too_many_unsubmitted")?List.of(new StudentRow(111L,"one",true),new StudentRow(112L,"two",true)):List.<StudentRow>of();
        assertThatThrownBy(() -> new SubmissionStats(recipients,submitted,percentage,unsubmitted)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void aZeroRecipientDenominatorHasNoPercentage() {
        var stats=new SubmissionStats(0,0,null,List.of());
        assertThat(stats.percentage()).isNull();assertThat(stats.unsubmitted()).isEmpty();
    }

    @ParameterizedTest @ValueSource(longs={0,4})
    void validSubmissionEndpointsAreNotChangedIntoUnknownValues(long submitted) {
        var expected=submitted==0?0.0:100.0;
        assertThat(new SubmissionStats(4,submitted,expected,List.of()).percentage()).isEqualTo(expected);
    }

    @Test void unsubmittedRowsAreAnImmutableSubsetOfTheUnsubmittedPopulation() {
        var source=new ArrayList<>(List.of(new StudentRow(111L,"one",true)));
        var stats=new SubmissionStats(4,3,75.0,source);source.clear();
        assertThat(stats.unsubmitted()).containsExactly(new StudentRow(111L,"one",true));
        assertThatThrownBy(() -> stats.unsubmitted().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
