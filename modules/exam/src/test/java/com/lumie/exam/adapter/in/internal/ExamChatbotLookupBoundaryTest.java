package com.lumie.exam.adapter.in.internal;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamService.ChatbotExamData;
import com.lumie.exam.api.ExamService.ChatbotExamDescriptor;
import com.lumie.exam.api.ExamService.ChatbotStudentScoreData;
import com.lumie.exam.application.dto.response.statistics.StudentGradeResponse;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.application.service.ChatbotExamQueryService;
import com.lumie.exam.application.service.GradeCalculator;
import com.lumie.exam.application.service.StatisticsCalculator;
import com.lumie.exam.application.service.StudentGradeQueryService;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.ExamResult;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.ExamSource;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExamChatbotLookupBoundaryTest {
    private static final String TENANT = "exam-test";
    private final ExamPersistencePort exams = mock(ExamPersistencePort.class);
    private final ExamResultPersistencePort results = mock(ExamResultPersistencePort.class);
    private final GradeCalculator grades = new GradeCalculator();
    private final StudentGradeQueryService studentGrades = mock(StudentGradeQueryService.class);
    private final ExamServiceAdapter api = new ExamServiceAdapter(results, exams, null, null, grades, studentGrades, null,
            new ChatbotExamQueryService(exams, results, new StatisticsCalculator(), grades));

    @BeforeEach
    void context() {
        TenantContextHolder.setTenant(TENANT);
        TenantContextHolder.setTenantId(7L);
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
    }

    @Test
    void scopesExamVisibilityAndSeparatesExactAssignmentLookup() {
        var descriptor = mock(ExamPersistencePort.ChatbotExamRow.class);
        when(descriptor.getId()).thenReturn(9L);
        when(descriptor.getName()).thenReturn("기말고사");
        when(descriptor.getCategory()).thenReturn(ExamCategory.GRADED);
        var cohort = List.of(21L);
        var page = SpringPaging.from(PageRequest.of(0, 21, Sort.by("id")));
        when(exams.findExactName("기말고사", cohort, page)).thenReturn(SpringPaging.from(new PageImpl<>(List.of(descriptor))));
        when(exams.findExactNameBySource("기말고사", ExamSource.ASSIGNMENT, page))
                .thenReturn(SpringPaging.from(new PageImpl<>(List.of(descriptor))));
        when(exams.findChatbotExamById(9L, ExamSource.EXAM_MANAGEMENT)).thenReturn(Optional.of(descriptor));
        assertThat(api.findExactChatbotExams(TENANT, "기말고사", List.of()).exams()).isEmpty();
        assertThat(api.getChatbotExam(TENANT, 9L, List.of())).isEmpty();
        verifyNoInteractions(exams, results);
        assertThat(api.getChatbotExam(TENANT, 9L, cohort)).isEmpty();
        when(results.existsVisibleChatbotResult(9L, cohort)).thenReturn(true);
        var expected = new ChatbotExamDescriptor(9L, "기말고사", "GRADED", null);
        assertThat(api.getChatbotExam(TENANT, 9L, cohort)).contains(expected);
        assertThat(api.getChatbotExam(TENANT, 9L, null)).contains(expected);
        assertThat(api.findExactChatbotExams(TENANT, " 기말고사 ", cohort).exams()).containsExactly(expected);
        assertThat(api.getChatbotAssignmentExam(TENANT, 9L)).isEmpty();
        when(exams.findChatbotExamById(9L, ExamSource.ASSIGNMENT)).thenReturn(Optional.of(descriptor));
        when(descriptor.getCreatedAt()).thenReturn(Instant.parse("2026-11-01T00:00:00Z"));
        assertThat(api.getChatbotAssignmentExam(TENANT, 9L).orElseThrow().createdAt())
                .isEqualTo("2026-11-01T00:00:00Z");
        assertThat(api.findExactChatbotAssignmentExams(TENANT, " 기말고사 ").totalCount()).isOne();
    }

    @Test
    void rejectsInvalidLookupBoundsBeforeQuerying() {
        for (String name : new String[] {null, " ", "a".repeat(201)}) {
            assertThatThrownBy(() -> api.findExactChatbotExams(TENANT, name, null))
                    .isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> api.findExactChatbotAssignmentExams(TENANT, name))
                    .isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> api.getChatbotStudentHistory(TENANT, null, null, 0, 1))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> api.getChatbotStudentHistory(TENANT, 21L, null, -1, 1))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> api.getChatbotStudentHistory(TENANT, 21L, null, 4, 1))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> api.getChatbotStudentHistory(TENANT, 21L, null, 0, 0))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> api.getChatbotStudentHistory(TENANT, 21L, null, 0, 51))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> api.summarizeChatbotExam(TENANT, 9L, List.of(), -1))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> api.summarizeChatbotExam(TENANT, 9L, List.of(), 10001))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(exams, results);
    }

    @Test
    void summarizesOnlyVisibleIdentitiesAndKeepsAnEmptyMean() {
        assertThatThrownBy(() -> api.summarizeChatbotExam(TENANT, 9L, null, null))
                .isInstanceOf(BusinessException.class);
        when(exams.existsById(9L)).thenReturn(true);
        assertThat(api.summarizeChatbotExam(TENANT, 9L, List.of(), null).averageScore()).isNull();
        var cohort = List.of(21L, 22L);
        var scores = List.of(score(60, 22L), score(50, 21L), score(55, 22L), score(65, null));
        when(results.findChatbotScores(9L, cohort, 80)).thenReturn(scores);
        var summary = api.summarizeChatbotExam(TENANT, 9L, cohort, 80);
        assertThat(summary.studentIds()).containsExactly(21L, 22L);
        assertThat(summary.resultCount()).isEqualTo(4);
        assertThat(summary.averageScore()).isEqualTo(57.5);
    }

    @Test
    void returnsRelativeHistoryUsingTheExamCohortAndKeepsMissingUpdateTime() {
        var exam = mock(Exam.class);
        when(exam.getId()).thenReturn(9L);
        when(exam.getName()).thenReturn("기말고사");
        when(exam.getCategory()).thenReturn(ExamCategory.GRADED);
        when(exam.getGradingType()).thenReturn(GradingType.RELATIVE);
        var result = mock(ExamResult.class);
        when(result.getExam()).thenReturn(exam);
        when(result.getStudentId()).thenReturn(21L);
        when(result.getTotalScore()).thenReturn(95);
        var page = SpringPaging.from(PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        when(results.findChatbotHistory(21L, 9L, page)).thenReturn(SpringPaging.from(new PageImpl<>(List.of(result), SpringPaging.toPageable(page), 2)));
        when(results.findByExamIdIn(List.of(9L))).thenReturn(List.of(result));

        var history = api.getChatbotStudentHistory(TENANT, 21L, 9L, 0, 1);
        assertThat(history.hasMore()).isTrue();
        assertThat(history.scores()).singleElement().satisfies(row -> {
            assertThat(row.grade()).isEqualTo(1);
            assertThat(row.asOf()).isNull();
        });

        when(exam.getGradingType()).thenReturn(GradingType.ABSOLUTE);
        when(result.getTotalScore()).thenReturn(85);
        when(result.getUpdatedAt()).thenReturn(Instant.parse("2026-11-01T00:00:00Z"));
        assertThat(api.getChatbotStudentHistory(TENANT, 21L, 9L, 0, 1).scores())
                .singleElement().satisfies(row -> {
                    assertThat(row.grade()).isEqualTo(2);
                    assertThat(row.asOf()).isEqualTo("2026-11-01T00:00:00Z");
                });
    }

    @Test
    void searchesBothExamSourcesWithNormalizedNameAndRetainsGradeSettings() {
        var official = mock(Exam.class);
        when(official.getId()).thenReturn(9L);
        when(official.getName()).thenReturn("English A");
        when(official.getCategory()).thenReturn(ExamCategory.GRADED);
        when(official.getGradingType()).thenReturn(GradingType.RELATIVE);
        when(official.getGradeScale()).thenReturn(GradeScale.FIVE_GRADE);
        when(official.getPassScore()).thenReturn(null);
        var assignment = mock(Exam.class);
        when(assignment.getId()).thenReturn(10L);
        when(assignment.getName()).thenReturn("English B");
        when(assignment.getCategory()).thenReturn(ExamCategory.PASS_FAIL);
        when(assignment.getPassScore()).thenReturn(75);
        when(exams.findBySource(ExamSource.EXAM_MANAGEMENT)).thenReturn(List.of(official));
        when(exams.findBySource(ExamSource.ASSIGNMENT)).thenReturn(List.of(assignment));
        var expected = List.of(new ChatbotExamData(9L, "English A", "GRADED", "RELATIVE", "FIVE_GRADE", null),
                new ChatbotExamData(10L, "English B", "PASS_FAIL", null, null, 75));
        assertThat(api.searchChatbotExams(TENANT, " ENGLISH ")).containsExactlyElementsOf(expected);
        assertThat(api.searchChatbotExams(TENANT, null)).containsExactlyElementsOf(expected);
        assertThat(api.searchChatbotExams(TENANT, "science")).isEmpty();
    }

    @Test
    void returnsScoreDetailsOnlyForTheRequestedStudentAndPreservesEmptyStatistics() {
        when(studentGrades.getStudentGrades(9L, SpringPaging.from(Pageable.unpaged()))).thenReturn(SpringPaging.from(Page.empty()));
        assertThat(api.getChatbotExamStatistics(TENANT, 9L).averageScore()).isNull();
        var recorded = Instant.parse("2026-11-01T00:00:00Z");
        var first = new StudentGradeResponse(21L, null, true, "first", 80, 2, 75, 2,
                ExamCategory.GRADED, null, recorded, 31L);
        var second = new StudentGradeResponse(22L, null, true, "second", 90, 1, 100, 1,
                ExamCategory.GRADED, null, recorded, 32L);
        when(studentGrades.getStudentGrades(9L, SpringPaging.from(Pageable.unpaged()))).thenReturn(SpringPaging.from(new PageImpl<>(List.of(first, second))));
        var exam = mock(Exam.class);
        when(exam.getName()).thenReturn("기말고사");
        when(exams.findById(9L)).thenReturn(Optional.of(exam));

        var summary = api.getChatbotExamStatistics(TENANT, 9L);
        assertThat(summary.resultCount()).isEqualTo(2);
        assertThat(summary.averageScore()).isEqualTo(85);
        assertThat(summary.scoreDistribution()).containsExactlyInAnyOrderEntriesOf(Map.of(80, 1L, 90, 1L));
        assertThat(api.getChatbotStudentScores(TENANT, 9L, 21L))
                .containsExactly(new ChatbotStudentScoreData(21L, 80, 2, null, "기말고사", recorded.toString()));
    }

    private static ExamResultPersistencePort.ChatbotScoreRow score(int value, Long studentId) {
        var row = mock(ExamResultPersistencePort.ChatbotScoreRow.class);
        when(row.getTotalScore()).thenReturn(value);
        when(row.getVisibleStudentId()).thenReturn(studentId);
        return row;
    }
}
