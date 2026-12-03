package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.ChatbotVisual.Metric;
import com.lumie.ai.application.dto.response.ChatbotVisual.Metrics;
import com.lumie.ai.application.dto.response.ChatbotVisual.Table;
import com.lumie.ai.application.dto.response.SemanticConversationState.Binding;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.ai.application.dto.response.SemanticConversationState.PendingSlot;
import com.lumie.ai.application.dto.response.SemanticConversationState.Resource;
import com.lumie.ai.application.dto.response.SemanticConversationState.Slot;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.exam.api.ExamChatbotService.GradeMode;
import com.lumie.exam.api.ExamChatbotService.GradeOutcome;
import com.lumie.exam.api.ExamChatbotService.GradeRow;
import java.math.BigDecimal;
import com.lumie.exam.api.ExamChatbotService.JobState;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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

    @Test
    void mixedStudentHistoryShowsMissingGradesAndFailingResultsWithoutExposingCanonicalIds() {
        var rows = List.of(new ScoreRow(501L, "영어", 7, null, false, null, null),
                new ScoreRow(502L, "독해", 88, 2, null, null, null));
        var query = new SemanticQuery.StudentScores(STUDENT, null, 0);
        var scoreHistory = ChatbotVisualComposer.compose(result(query,
                new StudentScores(700L, "테스트 학생", rows, 2, false, false)), "학생 성적");
        assertThat(((Table) scoreHistory.getLast()).rows()).containsExactly(
                List.of("영어", "7점", "—", "불합격"), List.of("독해", "88점", "2등급", "—"));
        assertThat(SemanticStorageJson.encode(scoreHistory).toString()).doesNotContain("501", "502", "700");

        var only = ChatbotVisualComposer.compose(result(query,
                new StudentScores(700L, "테스트 학생", List.of(rows.getLast()), 1, false, false)), "학생 성적");
        assertThat(((Metrics) only.getFirst()).metrics()).containsExactly(
                new Metric("점수", "88점"), new Metric("등급", "2등급"));
    }

    @Test
    void scopedEmptyStudentResultKeepsTheAuthorizedExamLabel() {
        var query = new SemanticQuery.StudentScores(STUDENT, new SemanticQuery.Target("영어", false), 0);
        var values = new StudentScores(700L, "테스트 학생", List.of(), 0, false, false);
        var answer = ChatbotVisualComposer.compose(result(query, values, List.of(
                binding(Slot.STUDENT, Kind.STUDENT, "내부 학생 참조"),
                binding(Slot.EXAM, Kind.EXAM, "영어"))), "학생 성적");
        assertThat(((Metrics) answer.getFirst()).title()).endsWith("영어").doesNotContain("내부 학생 참조");
        assertThat(((Metrics) answer.getFirst()).metrics()).containsExactly(new Metric("공식 성적 기록", "0건"));
    }

    @Test
    void labelsFilteredExamStatisticsAndKeepsAnOfficialUnchangedGradeProjection() {
        var exam = new SemanticQuery.Target("E1", false);
        var statistics = new SemanticQuery.ExamStatistics(exam, List.of(), new SemanticQuery.ScorePredicate("lt", 80));
        var answer = ChatbotVisualComposer.compose(result(statistics,
                new ExamStats(1, 79.0, List.of(new ScoreBand("70–79", 1, 100))), List.of(binding(Slot.EXAM, Kind.EXAM, "E1"))), "시험 통계");
        assertThat(((Metrics) answer.getFirst()).title()).contains("E1", "80점 미만");

        var projection = new SemanticQuery.ExamGradeProjection(exam, null, null, null, null);
        var official = ChatbotVisualComposer.compose(result(projection, new ExamGradeEvidence(
                GradeOutcome.AVAILABLE, GradeMode.ABSOLUTE, null, 100, null, false, false, List.of(new GradeRow(79, 3, 1)))), "시험 등급");
        assertThat(((Table) official.getFirst()).title()).isEqualTo("시험 등급");
        assertThat(((Table) official.getFirst()).rows()).containsExactly(List.of("79점", "3등급", "1명"));

        var unavailable = new ExamGradeEvidence(GradeOutcome.NOT_GRADED, null, null, null, null, false, false, List.of());
        assertThat(ChatbotVisualComposer.compose(result(projection, unavailable), "시험 등급")).isEmpty();
        var unavailableForClass = new ClassGradeEvidence(ClassGradeOutcome.NOT_GRADED, "E1", "A반", 5, true, false, List.of());
        assertThat(ChatbotVisualComposer.compose(result(new SemanticQuery.RelativeClassGradeProjection("E1", "A반", 5),
                unavailableForClass), "반별 등급")).isEmpty();
    }

    @Test
    void preservesIndependentQuestionCountWhenTheExamIsMissingOrEmpty() {
        var query = new SemanticQuery.ExamAndQnaOverview("E1");
        var available = ChatbotVisualComposer.compose(result(query,
                new ExamQnaOverviewEvidence(ExamOverviewOutcome.AVAILABLE, "E1", 3, new BigDecimal("82.5"), 4)), "시험·Q&A");
        assertThat(((Metrics) available.getFirst()).metrics()).contains(new Metric("평균 점수", "82.5점"));
        var empty = ChatbotVisualComposer.compose(result(query,
                new ExamQnaOverviewEvidence(ExamOverviewOutcome.NO_RESULTS, "E1", 0, null, 4)), "시험·Q&A");
        assertThat(((Metrics) empty.getFirst()).metrics()).contains(new Metric("평균 점수", "산출 불가"));
        var missing = ChatbotVisualComposer.compose(result(query,
                new ExamQnaOverviewEvidence(ExamOverviewOutcome.NOT_FOUND, "E1", 0, null, 4)), "시험·Q&A");
        assertThat(missing).containsExactly(new Metrics("시험·Q&A", List.of(new Metric("미답변 질문", "4건"))));
    }

    @ParameterizedTest
    @CsvSource({"PENDING, 대기, 0, 0, false", "PROCESSING, 진행 중, 10, 3, true",
            "COMPLETED, 완료, 10, 10, true", "FAILED, 실패, 10, 11, false", "FAILED, 실패, 10, -1, false"})
    void showsActualOmrStateAndSuppressesUnusableProgress(JobState state, String text, int total, int processed, boolean hasProgress) {
        var query = new SemanticQuery.OmrJobStatus(new SemanticQuery.Target("J1", false));
        var answer = ChatbotVisualComposer.compose(result(query, new OmrJobEvidence(state, total, processed, 0, 0, 0)), "채점 상태");
        assertThat(((Metrics) answer.getFirst()).metrics()).contains(new Metric("상태", text));
        assertThat(answer).hasSize(hasProgress ? 2 : 1);
    }

    @ParameterizedTest
    @CsvSource({"true, false, 퇴원 기록", "false, false, 확인한 퇴원 기록", "true, true, 확인한 퇴원 기록"})
    void withdrawalTableUsesVerifiedKoreanTimeAndQualifiesPartialCounts(boolean fullMonth, boolean truncated, String label) {
        var value = new StudentWithdrawals(List.of(new WithdrawalRow(52L, "테스트 학생", Instant.parse("2026-11-30T16:30:00Z"))),
                Instant.EPOCH, fullMonth, truncated);
        var answer = ChatbotVisualComposer.compose(result(new SemanticQuery.WithdrawalsThisMonth(), value), "퇴원 이력");
        assertThat(((Metrics) answer.getFirst()).metrics()).containsExactly(new Metric(label, "1건"));
        assertThat(((Table) answer.getLast()).rows()).containsExactly(List.of("테스트 학생", "2026-12-01 01:30"));
    }

    @Test
    void assignmentStatisticsDistinguishZeroDenominatorsAndKeepUnsubmittedNames() {
        var query = new SemanticQuery.SubmissionStatistics(new SemanticQuery.Target("A1", false), true);
        var empty = ChatbotVisualComposer.compose(result(query, new SubmissionStats(0, 0, null, List.of())), "제출률");
        assertThat(empty).hasSize(1);
        assertThat(((Metrics) empty.getFirst()).metrics()).contains(new Metric("제출률", "산출 불가"));
        var partial = ChatbotVisualComposer.compose(result(query,
                new SubmissionStats(2, 1, 50.0, List.of(new StudentRow(23L, null, true)))), "제출률");
        assertThat(((Table) partial.getLast()).rows()).containsExactly(List.of("이름 확인 불가"));
        var namesQuery = new SemanticQuery.AssignmentUnsubmitted("A1");
        var names = ChatbotVisualComposer.compose(result(namesQuery,
                new AssignmentUnsubmittedEvidence(AssignmentRateOutcome.FOUND, "A1", 1, List.of("학생"), 0, false)), "미제출자");
        assertThat(((Table) names.getLast()).rows()).containsExactly(List.of("학생"));
        assertThat(ChatbotVisualComposer.compose(result(namesQuery,
                new AssignmentUnsubmittedEvidence(AssignmentRateOutcome.NOT_FOUND, "A1", 0, List.of(), 0, false)), "미제출자")).isEmpty();
        var rate = new SemanticQuery.AssignmentSubmissionRate("A1");
        assertThat(ChatbotVisualComposer.compose(result(rate,
                new AssignmentSubmissionRateEvidence(AssignmentRateOutcome.AMBIGUOUS, "A1", 0, 0)), "제출률")).isEmpty();
    }

    @Test
    void comparesOnlyVerifiedAssignmentAndOfficialScores() {
        var query = new SemanticQuery.AssignmentScoreComparison("A1", "학생");
        var verified = ChatbotVisualComposer.compose(result(query,
                new AssignmentScoreComparisonEvidence(AssignmentScoreComparisonOutcome.VERIFIED, "A1", "학생", null, 90)), "공식 점수 대조");
        assertThat(((Table) verified.getFirst()).rows()).containsExactly(List.of("A1", "—", "90점"));
        assertThat(ChatbotVisualComposer.compose(result(query,
                new AssignmentScoreComparisonEvidence(AssignmentScoreComparisonOutcome.UNVERIFIED_LINK, "A1", "학생", 88, null)), "공식 점수 대조")).isEmpty();
    }

    @Test
    void distinguishesLearnerAndInstructorClassListsFromUnresolvedIdentities() {
        var student = new SemanticQuery.StudentClasses("학생");
        var teacher = new SemanticQuery.InstructorClasses("강사");
        assertThat(ChatbotVisualComposer.compose(result(student, new StudentClassList(StudentClassOutcome.FOUND,
                List.of("A반"), false)), "수강 중인 수업")).containsExactly(new Table("수강 중인 수업", List.of("수업"), List.of(List.of("A반"))));
        assertThat(ChatbotVisualComposer.compose(result(student, new StudentClassList(StudentClassOutcome.AMBIGUOUS,
                List.of(), false)), "수강 중인 수업")).isEmpty();
        assertThat(ChatbotVisualComposer.compose(result(teacher, new InstructorClassList(InstructorClassOutcome.FOUND,
                List.of("B반"), false)), "담당 수업")).containsExactly(new Table("담당 수업", List.of("수업"), List.of(List.of("B반"))));
        assertThat(ChatbotVisualComposer.compose(result(teacher, new InstructorClassList(InstructorClassOutcome.NOT_FOUND,
                List.of(), false)), "담당 수업")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"true, 답변 완료", "false, 미답변"})
    void qnaSeparatesStudentCommentsFromStaffCommentsAndCountsQuestionsInCases(boolean answered, String label) {
        var status = new SemanticQuery.QnaAnswerStatus(new SemanticQuery.Target("Q2", false));
        var answer = ChatbotVisualComposer.compose(result(status, new ContentQnaStatus(answered, 3, 1)), "답변 상태");
        assertThat(((Metrics) answer.getFirst()).metrics()).containsExactly(
                new Metric("답변 상태", label), new Metric("학생 댓글", "3건"), new Metric("직원 댓글", "1건"));
        var count = new SemanticQuery.QnaUnanswered(null, true);
        assertThat(ChatbotVisualComposer.compose(result(count, new Count(7)), "미답변 질문"))
                .containsExactly(new Metrics("미답변 질문", List.of(new Metric("집계", "7건"))));
    }

    @Test
    void registrationSummaryIncludesOnlyFoundResultsAndLabelsCompleteScope() {
        var query = new SemanticQuery.ExamRegistrationCheck("E1");
        var found = ChatbotVisualComposer.compose(result(query,
                new ExamRegistrationEvidence(ExamRegistrationOutcome.FOUND, "E1", 1, 0, 0, false)), "응시자 등록 여부");
        assertThat(((Metrics) found.getFirst()).title()).isEqualTo("응시자 등록 여부 · E1");
        assertThat(ChatbotVisualComposer.compose(result(query,
                new ExamRegistrationEvidence(ExamRegistrationOutcome.AMBIGUOUS, "E1", 0, 0, 0, false)), "응시자 등록 여부")).isEmpty();
    }

    private static Binding binding(Slot slot, Kind kind, String label) {
        return new Binding(new PendingSlot(0, slot, 0), new Resource(kind, 1L, label, List.of()));
    }

    private static Result result(SemanticQuery query, Values values) {
        return result(query, values, List.of());
    }

    private static Result result(SemanticQuery query, Values values, List<Binding> resources) {
        return new Result(query.metric(), query, "fixture", resources, values,
                new AccessScope(1, 10, "OWNER", List.of(), List.of(), true), Instant.EPOCH, true);
    }
}
