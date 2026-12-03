package com.lumie.exam.application.service;

import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.ExamSource;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class ExamSummaryStatisticsServiceTest {

    private final ExamSummaryStatisticsService service =
            new ExamSummaryStatisticsService(null, null, null, null, null);

    @Test
    void passFailStatisticsDoNotExposeDormantAcademicSettings() {
        Exam exam = exam(ExamCategory.PASS_FAIL);

        var response = service.buildExamStatistics(exam, List.of());

        assertThat(response.gradingType()).isNull();
        assertThat(response.gradeScale()).isNull();
    }

    @Test
    void gradedStatisticsKeepAcademicSettings() {
        Exam exam = exam(ExamCategory.GRADED);

        var response = service.buildExamStatistics(exam, List.of());

        assertThat(response.gradingType()).isEqualTo(GradingType.ABSOLUTE);
        assertThat(response.gradeScale()).isEqualTo(GradeScale.NINE_GRADE);
    }

    @Test
    void dashboardKeepsGradeScalesAccuracyAndMostCommonWrongAnswer() {
        var exams = mock(ExamPersistencePort.class);
        var results = mock(ExamResultPersistencePort.class);
        var dashboard = new ExamSummaryStatisticsService(exams, results, null, null, null);
        var exam = exam(ExamCategory.GRADED);
        ReflectionTestUtils.setField(exam, "id", 7L);
        given(exams.findBySource(ExamSource.EXAM_MANAGEMENT)).willReturn(List.of(exam));
        var aggregate = mock(ExamResultPersistencePort.ResultAggregateRow.class);
        given(aggregate.getResultCount()).willReturn(6L);
        given(aggregate.getScoreSum()).willReturn(40L);
        given(results.aggregateResults()).willReturn(aggregate);
        var grade = mock(ExamResultPersistencePort.GradeBucketRow.class);
        given(grade.getGradeScale()).willReturn(GradeScale.NINE_GRADE.name());
        given(grade.getGrade()).willReturn(2);
        given(grade.getCnt()).willReturn(4);
        given(results.aggregateGradeBuckets()).willReturn(List.of(grade));
        var correct = choice(7L, "1", true, 4);
        var incorrect = choice(7L, "2", false, 2);
        given(results.aggregateQuestionChoices()).willReturn(List.of(correct, incorrect));

        var response = dashboard.getDashboardStatistics();

        assertThat(response.totalExams()).isEqualTo(1);
        assertThat(response.totalResults()).isEqualTo(6);
        assertThat(response.overallAverageScore()).isEqualTo(6.7);
        assertThat(response.gradeDistribution().nineGrade().get(1).count()).isEqualTo(4);
        assertThat(response.gradeDistribution().fiveGrade()).hasSize(5).allMatch(bucket -> bucket.count() == 0);
        assertThat(response.typeAccuracyList()).singleElement().satisfies(type ->
                assertThat(type.accuracyRate()).isEqualTo(66.7));
        assertThat(response.topIncorrectQuestions()).singleElement().satisfies(question -> {
            assertThat(question.topWrongChoice()).isEqualTo("2");
            assertThat(question.incorrectRate()).isEqualTo(33.3);
            assertThat(question.topWrongChoiceRate()).isEqualTo(100);
        });
    }

    @Test
    void emptyDashboardStillReturnsBothZeroFilledScales() {
        var exams = mock(ExamPersistencePort.class);
        var results = mock(ExamResultPersistencePort.class);
        given(exams.findBySource(ExamSource.EXAM_MANAGEMENT)).willReturn(List.of());
        var dashboard = new ExamSummaryStatisticsService(exams, results, null, null, null);

        var response = dashboard.getDashboardStatistics();

        assertThat(response.totalResults()).isZero();
        assertThat(response.typeAccuracyList()).isEmpty();
        assertThat(response.gradeDistribution().nineGrade()).hasSize(9).allMatch(bucket -> bucket.count() == 0);
        verify(results, never()).aggregateGradeBuckets();
        verify(results, never()).aggregateQuestionChoices();
    }

    private static ExamResultPersistencePort.QuestionChoiceCountRow choice(
            long examId, String selected, boolean correct, int count) {
        var row = mock(ExamResultPersistencePort.QuestionChoiceCountRow.class);
        given(row.getExamId()).willReturn(examId);
        given(row.getQuestionNumber()).willReturn(1);
        given(row.getSelectedChoice()).willReturn(selected);
        given(row.getCorrect()).willReturn(correct);
        given(row.getCnt()).willReturn(count);
        return row;
    }

    private static Exam exam(ExamCategory category) {
        return Exam.create("시험", category, GradingType.ABSOLUTE, GradeScale.NINE_GRADE,
                1, Map.of("1", "1"), Map.of("1", 10), Map.of("1", "CHOICE"), 5);
    }
}
