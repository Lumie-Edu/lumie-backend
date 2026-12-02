package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.lumie.ai.application.dto.request.SemanticPendingField;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentAtomicOperation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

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

    static Stream<Arguments> invalidTypedConditions() {
        var target = new SemanticQuery.Target("기말고사", false);
        return Stream.of(
                Arguments.of("absent exam purpose", (Runnable) () -> new SemanticQuery.PurposeExam(target, null)),
                Arguments.of("unrecognized grade scale", (Runnable) () -> new SemanticQuery.ExamGradeProjection(target, null, 6, 80, 100)),
                Arguments.of("negative grade score", (Runnable) () -> new SemanticQuery.ExamGradeProjection(target, null, 5, -1, 100)),
                Arguments.of("too high grade score", (Runnable) () -> new SemanticQuery.ExamGradeProjection(target, null, 9, 10001, 100)),
                Arguments.of("zero maximum score", (Runnable) () -> new SemanticQuery.ExamGradeProjection(target, null, 9, 80, 0)),
                Arguments.of("too high maximum score", (Runnable) () -> new SemanticQuery.ExamGradeProjection(target, null, 9, null, 10001)),
                Arguments.of("negative pass score", (Runnable) () -> new SemanticQuery.ExamPassStatus(target, -1)),
                Arguments.of("too high pass score", (Runnable) () -> new SemanticQuery.ExamPassStatus(target, 10001)),
                Arguments.of("invalid relative class scale", (Runnable) () -> new SemanticQuery.RelativeClassGradeProjection("시험", "A반", 4)),
                Arguments.of("too short unanswered age", (Runnable) () -> new SemanticQuery.QnaUnanswered(0, true)),
                Arguments.of("too long unanswered age", (Runnable) () -> new SemanticQuery.QnaUnanswered(8761, false)),
                Arguments.of("paged class count", (Runnable) () -> new SemanticQuery.ClassMembers(target, 1, true)),
                Arguments.of("negative page", (Runnable) () -> new SemanticQuery.StudentScores(null, null, -1)),
                Arguments.of("name beyond bound", (Runnable) () -> new SemanticQuery.Target("가".repeat(201), false)),
                Arguments.of("scope beyond ten classes", (Runnable) () -> new SemanticQuery.DistinctStudents(
                        IntStream.range(0, 11).mapToObj(number -> new SemanticQuery.Target(number + "반", false)).toList())),
                Arguments.of("body without title", (Runnable) () -> new SemanticQuery.AnnouncementDraft(null, "본문")),
                Arguments.of("title without body", (Runnable) () -> new SemanticQuery.AnnouncementDraft("제목", null)),
                Arguments.of("blank body", (Runnable) () -> new SemanticQuery.AnnouncementDraft("제목", " ")),
                Arguments.of("overlong body", (Runnable) () -> new SemanticQuery.AnnouncementDraft("제목", "가".repeat(2001))),
                Arguments.of("invalid page draft calendar", (Runnable) () -> new SemanticQuery.ScheduleInputDraft(0, null, null, null)),
                Arguments.of("invalid weekday", (Runnable) () -> new SemanticQuery.WeeklyAnalysisRequirements(8)),
                Arguments.of("partial time", (Runnable) () -> new SemanticQuery.ScheduleInputDraft(1, 9, null, "메모")),
                Arguments.of("invalid hours", (Runnable) () -> new SemanticQuery.ScheduleInputDraft(1, 24, 0, "메모")),
                Arguments.of("invalid minutes", (Runnable) () -> new SemanticQuery.ScheduleInputDraft(1, 9, 60, "메모")),
                Arguments.of("incomplete reminder preview", (Runnable) () -> new SemanticQuery.SchedulePreview(null, 9, 30, "메모")),
                Arguments.of("assignment recipient count with student ID", (Runnable) () ->
                        new SemanticQuery.AssignmentAtomicRead(AssignmentAtomicOperation.RECIPIENT_COUNT, "9", "11", null)),
                Arguments.of("current submission count with historical cutoff", (Runnable) () ->
                        new SemanticQuery.AssignmentAtomicRead(AssignmentAtomicOperation.CURRENT_SUBMISSIONS, "9", null, Instant.EPOCH)),
                Arguments.of("assignment ID with leading zero", (Runnable) () ->
                        new SemanticQuery.AssignmentAtomicRead(AssignmentAtomicOperation.CURRENT_SUBMISSIONS, "09", null, null)),
                Arguments.of("assignment ID beyond long range", (Runnable) () ->
                        new SemanticQuery.AssignmentAtomicRead(AssignmentAtomicOperation.CURRENT_SUBMISSIONS, "9223372036854775808", null, null)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTypedConditions")
    void rejectsInvalidTypedConditions(String reason, Runnable instantiate) {
        assertThatThrownBy(instantiate::run).as(reason).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void acceptsExactSupportedBoundsWithoutChangingTypedConditions() {
        var exam = new SemanticQuery.Target(" 기말고사 ", false);
        assertThat(exam.name()).isEqualTo("기말고사");
        assertThat(new SemanticQuery.ExamGradeProjection(exam, SemanticQuery.GradingType.ABSOLUTE, 5, 0, 10000)
                .maxScore()).isEqualTo(10000);
        assertThat(new SemanticQuery.ExamPassStatus(exam, 10000).score()).isEqualTo(10000);
        assertThat(new SemanticQuery.QnaUnanswered(8760, null).countOnly()).isFalse();
        assertThat(new SemanticQuery.DistinctStudents(null).classes()).isEmpty();
        assertThat(new SemanticQuery.ScheduleInputDraft(7, 23, 59, "가상 메모").missingField()).isNull();
        var submission = new SemanticQuery.AssignmentAtomicRead(AssignmentAtomicOperation.SUBMISSION_SCORE,
                Long.toString(Long.MAX_VALUE), "1", null);
        assertThat(submission.studentId()).isOne();
        assertThat(submission.assignmentId()).isEqualTo(Long.MAX_VALUE);
        assertThat(submission.missingField()).isNull();
        assertThat(new SemanticQuery.AssignmentAtomicRead(AssignmentAtomicOperation.HISTORICAL_UNSUBMITTED,
                "9", null, null).missingField()).isEqualTo(SemanticPendingField.ASSIGNMENT_AS_OF);
    }
}
