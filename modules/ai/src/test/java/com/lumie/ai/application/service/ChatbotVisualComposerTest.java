package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.ChatbotVisual.Metric;
import com.lumie.ai.application.dto.response.ChatbotVisual.Metrics;
import com.lumie.ai.application.dto.response.ChatbotVisual.Table;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.exam.api.ExamChatbotService.GradeRow;
import com.lumie.exam.api.ExamChatbotService.JobState;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ChatbotVisualComposerTest {
    private static final SemanticQuery.StudentTarget STUDENT = new SemanticQuery.StudentTarget("테스트 학생", false, null);

    @Test
    void studentHistoryShowsOfficialRowsAndKeepsTheRecordedCountSeparateFromTableLimits() {
        var query = new SemanticQuery.StudentScores(STUDENT, null, 0);
        var rows = IntStream.range(0, 52)
                .mapToObj(index -> new ScoreRow(1000L + index, "시험 " + index, 83, 2, null, "MOCK", null))
                .toList();
        var visuals = ChatbotVisualComposer.compose(result(query, new StudentScores(998L, "테스트 학생", rows, 60, true, true)), "학생 성적");

        assertThat(visuals).hasSize(2);
        assertThat(((Metrics) visuals.getFirst()).metrics()).containsExactly(new Metric("공식 성적 기록", "60건"));
        var table = (Table) visuals.getLast();
        assertThat(table.rows()).hasSize(50);
        assertThat(table.title()).contains("50");
        assertThat(table.rows().getFirst()).containsExactly("시험 0", "83점", "2등급", "—");
    }

    @Test
    void singleExamResultShowsScoreAndPassStatusWithoutInventingAGrade() {
        var query = new SemanticQuery.StudentScores(STUDENT, new SemanticQuery.Target("영어 시험", false), 0);
        var rows = List.of(new ScoreRow(999L, "영어 시험", 82, null, true, "PNP", null));
        var visuals = ChatbotVisualComposer.compose(result(query, new StudentScores(998L, "테스트 학생", rows, 1, false, false)), "학생 성적");

        assertThat(visuals).hasSize(1);
        var card = (Metrics) visuals.getFirst();
        assertThat(card.title()).contains("테스트 학생", "영어 시험");
        assertThat(card.metrics()).containsExactly(new Metric("점수", "82점"), new Metric("합격 여부", "합격"));
    }

    @Test
    void emptyOfficialRecordsShowZeroWithoutClaimingTheStudentWasAbsent() {
        var query = new SemanticQuery.StudentScores(STUDENT, null, 0);
        var visuals = ChatbotVisualComposer.compose(result(query,
                new StudentScores(998L, "테스트 학생", List.of(), 0, false, false)), "학생 성적");
        assertThat(visuals).containsExactly(new Metrics("테스트 학생 · 공식 성적",
                List.of(new Metric("공식 성적 기록", "0건"))));
    }

    @Test
    void distinguishesConfirmedUnregisteredFromUnlinkedAndUnconfirmedApplicants() {
        var query = new SemanticQuery.ExamRegistrationCheck("E1");
        var visuals = ChatbotVisualComposer.compose(result(query,
                new ExamRegistrationEvidence(ExamRegistrationOutcome.FOUND, "E1", 3, 1, 2, true)), "응시자 등록 여부");
        var card = (Metrics) visuals.getFirst();
        assertThat(card.title()).contains("E1", "확인한 범위");
        assertThat(card.metrics()).containsExactly(
                new Metric("등록 확인 · 시험 미연결", "3명"),
                new Metric("등록 일치 없음", "1명"),
                new Metric("확인 불가", "2명"));
    }

    @Test
    void showsOnlyVerifiedPassRateAndLeavesUnavailableRateWithoutAVisual() {
        var query = new SemanticQuery.ExamPassRateCoverage("E4");
        var available = ChatbotVisualComposer.compose(result(query,
                new ExamPassRateCoverageEvidence(ExamPassRateCoverageOutcome.AVAILABLE, "E4", 8, 5)), "시험 합격률");
        assertThat(((Metrics) available.getFirst()).metrics()).contains(new Metric("합격률", "62.5%"));
        assertThat(available.getLast().getClass().getSimpleName()).isEqualTo("BarChart");
        assertThat(ChatbotVisualComposer.compose(result(query,
                new ExamPassRateCoverageEvidence(ExamPassRateCoverageOutcome.NO_THRESHOLD, "E4", 8, 0)), "시험 합격률"))
                .isEmpty();
    }

    @Test
    void showsRequestedGradeScaleAsAHypotheticalTable() {
        var query = new SemanticQuery.RelativeClassGradeProjection("E2", "A반", 5);
        var visuals = ChatbotVisualComposer.compose(result(query,
                new ClassGradeEvidence(ClassGradeOutcome.AVAILABLE, "E2", "A반", 5, true, true,
                        List.of(new GradeRow(90, 2, 3)))), "반별 상대등급 조회");
        var table = (Table) visuals.getFirst();
        assertThat(table.title()).contains("A반", "5등급제", "가상 계산", "일부");
        assertThat(table.rows()).containsExactly(List.of("90점", "2등급", "3명"));
    }

    @Test
    void showsGradingProgressAndDoesNotSubstituteScoresForFailures() {
        var query = new SemanticQuery.OmrJobStatus(new SemanticQuery.Target("J2", false));
        var visuals = ChatbotVisualComposer.compose(result(query,
                new OmrJobEvidence(JobState.FAILED, 10, 8, 6, 2, 4)), "OMR 채점 상태");
        assertThat(((Metrics) visuals.getFirst()).metrics()).contains(
                new Metric("상태", "실패"), new Metric("실패", "2장"), new Metric("저장된 공식 성적", "4건"));
        var progress = SemanticStorageJson.encode(visuals.getLast());
        assertThat(progress.path("type").asText()).isEqualTo("progress");
        assertThat(progress.path("value").asLong()).isEqualTo(8);
        assertThat(progress.path("total").asLong()).isEqualTo(10);
    }

    @Test
    void showsAssignmentProgressAndTheConfirmedUnansweredQuestionCount() {
        var assignment = new SemanticQuery.AssignmentSubmissionRate("A1");
        var submitted = ChatbotVisualComposer.compose(result(assignment,
                new AssignmentSubmissionRateEvidence(AssignmentRateOutcome.FOUND, "A1", 8, 5)), "제출률");
        assertThat(((Metrics) submitted.getFirst()).metrics()).contains(new Metric("미제출", "3명"));
        assertThat(SemanticStorageJson.encode(submitted.getLast()).path("value").asInt()).isEqualTo(5);

        var qna = new SemanticQuery.QnaUnanswered(24, false);
        var unanswered = ChatbotVisualComposer.compose(result(qna,
                new ContentQnaList(List.of("테스트 질문"), 7)), "미답변 질문");
        assertThat(((Metrics) unanswered.getFirst()).title()).contains("24시간");
        assertThat(((Metrics) unanswered.getFirst()).metrics()).containsExactly(new Metric("미답변", "7건"));
        assertThat(((Table) unanswered.getLast()).rows()).containsExactly(List.of("테스트 질문"));
    }

    @Test
    void showsZeroExamResultsWithoutProducingABarChartOrAnAverageOfZero() {
        var query = new SemanticQuery.ExamStatistics(new SemanticQuery.Target("E0", false), List.of(), null);
        var visuals = ChatbotVisualComposer.compose(result(query, new ExamStats(0, null, List.of())), "시험 통계");
        assertThat(visuals).containsExactly(new Metrics("시험 통계",
                List.of(new Metric("응시 인원", "0명"), new Metric("평균 점수", "산출 불가"))));
    }

    private static Result result(SemanticQuery query, Values values) {
        return new Result(query.metric(), query, "fixture", List.of(), values,
                new AccessScope(1, 10, "OWNER", List.of(), List.of(), true), Instant.EPOCH, true);
    }
}
