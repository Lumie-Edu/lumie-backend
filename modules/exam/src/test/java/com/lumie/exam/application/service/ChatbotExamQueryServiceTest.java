package com.lumie.exam.application.service;

import com.lumie.common.adapter.paging.SpringPaging;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.domain.entity.ExamResult;
import com.lumie.exam.test.ExamFixtures;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

class ChatbotExamQueryServiceTest {
    private final ExamPersistencePort exams=mock(ExamPersistencePort.class);
    private final ExamResultPersistencePort results=mock(ExamResultPersistencePort.class);
    private final ChatbotExamQueryService service=new ChatbotExamQueryService(exams,results,new StatisticsCalculator(),new GradeCalculator());
    private void scores(List<Integer> values) {
        when(exams.existsById(1L)).thenReturn(true);
        var rows = new java.util.ArrayList<ExamResultPersistencePort.ChatbotScoreRow>();
        for (int index = 0; index < values.size(); index++) {
            rows.add(score(values.get(index), 11L + index));
        }
        when(results.findChatbotScores(1L, null, null)).thenReturn(rows);
    }
    @Test void statisticsUseTheOfficialMeanAndScoreBandDefinitions() {
        scores(List.of(60,80,100));
        var found=service.summarize(1L,null,null);
        assertThat(found.examId()).isEqualTo(1L);
        assertThat(found.resultCount()).isEqualTo(3);
        assertThat(found.averageScore()).isEqualTo(80);
        assertThat(found.scoreBands()).filteredOn(row -> row.count()>0).extracting(row -> row.range()).containsExactly("90-100","80-89","60-69");
        assertThat(found.studentIds()).containsExactly(11L,12L,13L);
    }
    @Test void emptyExamAverageIsUncalculableRatherThanZero() {
        scores(List.of());
        var found=service.summarize(1L,null,null);
        assertThat(found.resultCount()).isZero();
        assertThat(found.averageScore()).isNull();
        assertThat(found.scoreBands()).isEmpty();
    }
    @Test void cohortAndExclusiveScoreBoundAreCombinedWithoutBroadening() {
        when(exams.existsById(1L)).thenReturn(true);
        when(results.findChatbotScores(1L, List.of(11L, 12L), 80)).thenReturn(List.of(score(60, 11L)));
        var found=service.summarize(1L,List.of(11L,12L),80);
        assertThat(found.resultCount()).isEqualTo(1);
        assertThat(found.averageScore()).isEqualTo(60);
        assertThat(found.studentIds()).containsExactly(11L);
    }
    @Test void emptyVisibleSetHasNoExamMetadataOrScores() {
        assertThat(service.findExact("시험",List.of()).exams()).isEmpty();
        assertThat(service.get(1L,List.of())).isEmpty();
        verifyNoInteractions(exams,results);
    }
    @Test void studentHistoryUsesStudentIdentityAndTheCurrentOfficialGradeRule() {
        var exam=ExamFixtures.aGradedExam(1);ReflectionTestUtils.setField(exam,"id",501L);
        var row=ExamResult.create(exam,42L,60);row.assignGrade(6);
        var page=SpringPaging.from(org.springframework.data.domain.PageRequest.of(0,50,org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC,"createdAt","id")));
        when(results.findChatbotHistory(42L,501L,page)).thenReturn(com.lumie.common.paging.PageResult.of(List.of(row),page,1));
        var found=service.studentHistory(42L,501L,0,50);
        assertThat(found.scores()).hasSize(1);
        assertThat(found.scores().getFirst().studentId()).isEqualTo(42L);
        assertThat(found.scores().getFirst().grade()).isEqualTo(4);
        assertThat(found.scores().getFirst().score()).isEqualTo(60);
        verifyNoInteractions(exams);
    }

    @ParameterizedTest
    @ValueSource(booleans={true,false})
    void restrictedExamMetadataRequiresACurrentVisibleResult(boolean visible) {
        var exam = mock(ExamPersistencePort.ChatbotExamRow.class);
        when(exam.getId()).thenReturn(1L);
        when(exam.getCategory()).thenReturn(com.lumie.exam.domain.vo.ExamCategory.GRADED);
        when(exams.findChatbotExamById(1L,com.lumie.exam.domain.vo.ExamSource.EXAM_MANAGEMENT)).thenReturn(Optional.of(exam));
        when(results.existsVisibleChatbotResult(1L,List.of(42L))).thenReturn(visible);
        assertThat(service.get(1L,List.of(42L)).isPresent()).isEqualTo(visible);
        verify(results).existsVisibleChatbotResult(1L,List.of(42L));
    }

    @Test void unlinkedHistoricalScoresRemainInTheAcademyAggregateWithoutAnIdentity() {
        when(exams.existsById(1L)).thenReturn(true);
        when(results.findChatbotScores(1L, null, null)).thenReturn(List.of(score(90, 11L), score(70, null)));
        var found = service.summarize(1L, null, null);
        assertThat(found.resultCount()).isEqualTo(2);
        assertThat(found.averageScore()).isEqualTo(80);
        assertThat(found.studentIds()).containsExactly(11L);
    }

    private record ScoreRow(int totalScore, Long visibleStudentId)
            implements ExamResultPersistencePort.ChatbotScoreRow {
        @Override public int getTotalScore() { return totalScore; }
        @Override public Long getVisibleStudentId() { return visibleStudentId; }
    }

    private ScoreRow score(int totalScore, Long visibleStudentId) {
        return new ScoreRow(totalScore, visibleStudentId);
    }
}
