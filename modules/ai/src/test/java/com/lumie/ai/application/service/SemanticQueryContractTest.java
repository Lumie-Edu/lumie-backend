package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.lumie.ai.application.dto.request.SemanticQuery;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SemanticQueryContractTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void strictWireReferencesRequireAnExplicitSourceFlag() throws Exception {
        var strict=com.lumie.ai.application.dto.SemanticJson.strictCopy(mapper);
        assertThatThrownBy(() -> strict.readValue("""
                {"metric":"classes.members","classTarget":{"name":"A반"},"page":0}
                """,SemanticQuery.class)).hasMessageContaining("fromContext");
        assertThat(strict.readValue("""
                {"metric":"classes.members","classTarget":{"name":"A반","fromContext":false},"page":0}
                """,SemanticQuery.class)).isInstanceOf(SemanticQuery.ClassMembers.class);
    }

    @Test void studentAndExamNamesStayInDifferentSlots() throws Exception {
        var query = mapper.readValue("""
                {"metric":"students.exam_scores","student":{"name":"가상 학생","fromContext":false},"exam":{"name":"가상 시험","fromContext":false}}
                """, SemanticQuery.class);
        assertThat(query).isInstanceOf(SemanticQuery.StudentScores.class);
        var scores = (SemanticQuery.StudentScores) query;
        assertThat(scores.student().name()).isEqualTo("가상 학생");
        assertThat(scores.exam().name()).isEqualTo("가상 시험");
    }

    @Test void unrelatedMetricHasNoExecutableSubtype() {
        assertThatThrownBy(() -> mapper.readValue("""
                {"metric":"billing.remaining_student_quota"}
                """, SemanticQuery.class)).isInstanceOf(com.fasterxml.jackson.databind.exc.InvalidTypeIdException.class);
    }

    @Test void unsupportedConditionIsRejectedInsteadOfDiscarded() {
        assertThatThrownBy(() -> mapper.readValue("""
                {"metric":"exams.statistics","exam":{"name":"가상 시험","fromContext":false},"registeredOnly":true}
                """, SemanticQuery.class)).isInstanceOf(UnrecognizedPropertyException.class);
    }

    @Test void targetCannotSmuggleAnId() {
        assertThatThrownBy(() -> mapper.readValue("""
                {"metric":"exams.find","exam":{"name":"가상 시험","fromContext":false,"id":9}}
                """, SemanticQuery.class)).isInstanceOf(UnrecognizedPropertyException.class);
    }

    @Test void inactivePopulationCannotUseActiveMetric() {
        assertThatThrownBy(() -> new SemanticQuery.ActiveCount(false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void inclusiveOperatorIsNeverChangedIntoAnExclusiveOperator() {
        assertThatThrownBy(() -> new SemanticQuery.ScorePredicate("lte",80)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void targetMustHaveOneNonblankSource() {
        assertThatThrownBy(() -> new SemanticQuery.Target("   ",false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SemanticQuery.Target("시험",true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SemanticQuery.Target(null,false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void classScopeIsImmutableAfterValidation() {
        var source = new ArrayList<>(List.of(new SemanticQuery.Target("가상 A반",false)));
        var query = new SemanticQuery.ExamStatistics(new SemanticQuery.Target("시험",false),source,null);
        source.clear();
        assertThat(query.classScope()).hasSize(1);
        assertThatThrownBy(() -> query.classScope().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void pageAndThresholdBoundsAreEnforcedWithoutCoercion() {
        assertThatThrownBy(() -> new SemanticQuery.ActiveList(true,4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SemanticQuery.ScorePredicate("lt",-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
