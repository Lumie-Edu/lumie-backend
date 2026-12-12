package com.lumie.exam.application.service;

import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.exam.application.dto.response.ExamListItemResponse;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort.ExamListAggregateRow;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.ExamSource;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class ExamQueryServiceTest {

    private static final PageQuery PAGE = PageQuery.of(0, 20, List.of());
    private static final Instant CREATED_AT = Instant.parse("2026-08-05T00:00:00Z");
    private static final Instant UPDATED_AT = Instant.parse("2026-08-06T00:00:00Z");

    @Mock private ExamPersistencePort exams;
    @Mock private ExamResultPersistencePort results;
    @InjectMocks private ExamQueryService service;

    @Test
    void nullSearchUsesUnfilteredExamListAndSkipsAggregationForAnEmptyPage() {
        given(exams.findBySource(ExamSource.EXAM_MANAGEMENT, PAGE))
                .willReturn(PageResult.of(List.of(), PAGE, 0));

        PageResult<ExamListItemResponse> page = service.listExams(PAGE, null);

        assertThat(page.items()).isEmpty();
        assertThat(page.total()).isZero();
        verify(exams).findBySource(ExamSource.EXAM_MANAGEMENT, PAGE);
        verifyNoInteractions(results);
    }

    @Test
    void searchTrimsInputAndMapsGradedAndPassFailExamsWithOptionalAggregates() {
        Exam graded = exam(41L, "Final exam", ExamCategory.GRADED, false);
        Exam passFail = exam(42L, "Vocabulary check", ExamCategory.PASS_FAIL, true);
        given(exams.findBySourceAndNameContainingIgnoreCase(
                ExamSource.EXAM_MANAGEMENT, "midterm", PAGE))
                .willReturn(PageResult.of(List.of(graded, passFail), PAGE, 2));
        given(results.aggregateExamList(List.of(41L, 42L)))
                .willReturn(List.of(new Aggregate(41L, 8L, 83.5)));

        PageResult<ExamListItemResponse> page = service.listExams(PAGE, "  midterm  ");

        assertThat(page.items()).hasSize(2);
        ExamListItemResponse gradedItem = page.items().get(0);
        assertThat(gradedItem.name()).isEqualTo("Final exam");
        assertThat(gradedItem.gradingType()).isEqualTo(GradingType.RELATIVE);
        assertThat(gradedItem.gradeScale()).isEqualTo(GradeScale.NINE_GRADE);
        assertThat(gradedItem.passScore()).isNull();
        assertThat(gradedItem.participantCount()).isEqualTo(8L);
        assertThat(gradedItem.averageScore()).isEqualTo(83.5);

        ExamListItemResponse passFailItem = page.items().get(1);
        assertThat(passFailItem.name()).isEqualTo("Vocabulary check");
        assertThat(passFailItem.gradingType()).isNull();
        assertThat(passFailItem.gradeScale()).isNull();
        assertThat(passFailItem.passScore()).isEqualTo(70);
        assertThat(passFailItem.participantCount()).isZero();
        assertThat(passFailItem.averageScore()).isNull();

        verify(exams).findBySourceAndNameContainingIgnoreCase(
                ExamSource.EXAM_MANAGEMENT, "midterm", PAGE);
    }

    private static Exam exam(Long id, String name, ExamCategory category, boolean passFail) {
        Exam exam = mock(Exam.class);
        given(exam.getId()).willReturn(id);
        given(exam.getName()).willReturn(name);
        given(exam.getCategory()).willReturn(category);
        given(exam.isPassFail()).willReturn(passFail);
        given(exam.getTotalQuestions()).willReturn(10);
        given(exam.calculateTotalPossibleScore()).willReturn(100);
        given(exam.getCreatedAt()).willReturn(CREATED_AT);
        given(exam.getUpdatedAt()).willReturn(UPDATED_AT);
        if (passFail) {
            given(exam.getPassScore()).willReturn(70);
        } else {
            given(exam.getGradingType()).willReturn(GradingType.RELATIVE);
            given(exam.getGradeScale()).willReturn(GradeScale.NINE_GRADE);
        }
        return exam;
    }

    private record Aggregate(Long examId, long participantCount, Double averageScore)
            implements ExamListAggregateRow {
        @Override public Long getExamId() { return examId; }
        @Override public long getParticipantCount() { return participantCount; }
        @Override public Double getAverageScore() { return averageScore; }
    }
}
