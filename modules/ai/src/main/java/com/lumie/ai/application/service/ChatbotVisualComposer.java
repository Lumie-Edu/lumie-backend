package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.ChatbotVisual;
import com.lumie.ai.application.dto.response.ChatbotVisual.BarChart;
import com.lumie.ai.application.dto.response.ChatbotVisual.Metric;
import com.lumie.ai.application.dto.response.ChatbotVisual.Metrics;
import com.lumie.ai.application.dto.response.ChatbotVisual.Point;
import com.lumie.ai.application.dto.response.ChatbotVisual.Progress;
import com.lumie.ai.application.dto.response.ChatbotVisual.Table;
import com.lumie.ai.application.dto.response.SemanticConversationState.Binding;
import com.lumie.ai.application.dto.response.SemanticConversationState.Resource;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.exam.api.ExamChatbotService.GradeOutcome;
import com.lumie.exam.api.ExamChatbotService.GradeRow;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

final class ChatbotVisualComposer {
    private static final int DISPLAY_ROWS = 50;
    private static final DateTimeFormatter KST = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.of("Asia/Seoul"));

    private ChatbotVisualComposer() {}

    static List<ChatbotVisual> compose(Result result, String label) {
        String scope = result.resources().stream().map(Binding::resource)
                .filter(resource -> switch (resource.kind()) {
                    case EXAM, CLASS, ASSIGNMENT, ANNOUNCEMENT, QNA, GRADING_JOB -> true;
                    case STUDENT, REPORT_JOB -> false;
                })
                .map(Resource::label).distinct().collect(java.util.stream.Collectors.joining(" · "));
        String title = scope.isEmpty() ? label : label + " · " + scope;
        String qualified = withCondition(title, result.query());

        return switch (result.values()) {
            case StudentScores scores -> studentScores(scope, scores);
            case ExamStats stats -> exam(qualified, stats);
            case ExamGradeEvidence grades when grades.outcome() == GradeOutcome.AVAILABLE ->
                    gradeTable(title, grades.scale(), grades.hypothetical(), grades.truncated(), grades.rows());
            case ClassGradeEvidence grades when grades.outcome() == ClassGradeOutcome.AVAILABLE ->
                    gradeTable(title + " · " + grades.examName() + " · " + grades.className(),
                            grades.scale(), grades.hypothetical(), grades.truncated(), grades.rows());
            case ExamPassRateCoverageEvidence stats when stats.outcome() == ExamPassRateCoverageOutcome.AVAILABLE ->
                    passRate(title + " · " + stats.examName(), stats);
            case ExamRegistrationEvidence stats when stats.outcome() == ExamRegistrationOutcome.FOUND ->
                    examRegistration(title + " · " + stats.examName(), stats);
            case ExamQnaOverviewEvidence stats -> examQnaOverview(title, stats);
            case OmrJobEvidence job -> omrJob(title, job);
            case StudentWithdrawals history -> withdrawals(title, history);
            case Students students -> withTable(new Metrics(title, List.of(new Metric("조회 대상", students.totalCount() + "명"))),
                    "학생 명단", List.of("학생"), nameRows(students.students().stream().map(StudentRow::studentName).toList()));
            case Count count -> List.of(new Metrics(qualified, List.of(new Metric("집계", count.count()
                    + (result.query() instanceof SemanticQuery.QnaUnanswered ? "건" : "명")))));
            case SubmissionStats stats -> submissions(title, stats.recipientCount(), stats.submittedCount(),
                    stats.unsubmitted().stream().map(StudentRow::studentName).toList());
            case AssignmentSubmissionRateEvidence stats when stats.outcome() == AssignmentRateOutcome.FOUND ->
                    submissions(stats.assignmentName(), stats.recipientCount(), stats.submittedCount(), List.of());
            case AssignmentUnsubmittedEvidence list when list.outcome() == AssignmentRateOutcome.FOUND ->
                    withTable(new Metrics(title + " · " + list.assignmentName(),
                                    List.of(new Metric("미제출", list.unsubmittedCount() + "명"))),
                            "미제출 학생", List.of("학생"), nameRows(list.studentNames()));
            case AssignmentScoreComparisonEvidence scores when scores.outcome() == AssignmentScoreComparisonOutcome.VERIFIED ->
                    table(title + " · " + scores.studentName(), List.of("과제", "과제 기록", "공식 시험"),
                            List.of(List.of(scores.assignmentName(), scoreLabel(scores.assignmentScore()),
                                    scoreLabel(scores.officialExamScore()))));
            case StudentClassList list when list.outcome() == StudentClassOutcome.FOUND ->
                    names(title, "수업", list.classNames());
            case InstructorClassList list when list.outcome() == InstructorClassOutcome.FOUND ->
                    names(title, "수업", list.classNames());
            case ContentQnaList list -> withTable(new Metrics(qualified, List.of(new Metric("미답변", list.totalCount() + "건"))),
                    "미답변 질문 목록", List.of("질문"), nameRows(list.titles()));
            case ContentQnaStatus status -> List.of(new Metrics(title, List.of(
                    new Metric("답변 상태", status.answered() ? "답변 완료" : "미답변"),
                    new Metric("학생 댓글", status.studentComments() + "건"),
                    new Metric("직원 댓글", status.staffComments() + "건"))));
            default -> List.of();
        };
    }

    private static List<ChatbotVisual> studentScores(String scope, StudentScores scores) {
        String title = scores.studentName() + " · 공식 성적";
        if (scores.totalCount() == 1 && scores.scores().size() == 1) {
            var score = scores.scores().getFirst();
            var metrics = new ArrayList<Metric>();
            metrics.add(new Metric("점수", score.score() + "점"));
            if (score.grade() != null) metrics.add(new Metric("등급", score.grade() + "등급"));
            if (score.passed() != null) metrics.add(new Metric("합격 여부", passLabel(score.passed())));
            return List.of(new Metrics(title + " · " + score.examName(), metrics));
        }
        var count = new Metric("공식 성적 기록", scores.totalCount() + "건");
        var rows = scores.scores().stream()
                .map(score -> List.of(score.examName(), score.score() + "점",
                        score.grade() == null ? "—" : score.grade() + "등급",
                        score.passed() == null ? "—" : passLabel(score.passed())))
                .toList();
        return withTable(new Metrics(scope.isEmpty() ? title : title + " · " + scope, List.of(count)),
                "시험별 공식 성적", List.of("시험", "점수", "등급", "합격 여부"), rows);
    }

    private static String passLabel(boolean passed) {
        return passed ? "합격" : "불합격";
    }

    private static List<ChatbotVisual> exam(String title, ExamStats stats) {
        var bands = stats.scoreBands();
        String average = stats.averageScore() == null ? "산출 불가" : String.format(Locale.ROOT, "%.2f점", stats.averageScore());
        var metrics = new Metrics(title, List.of(
                new Metric("응시 인원", stats.resultCount() + "명"), new Metric("평균 점수", average)));
        if (bands.isEmpty()) return List.of(metrics);
        return List.of(metrics,
                new BarChart(title + " · 점수 분포", "명", bands.stream()
                        .map(band -> new Point(band.range(), band.count())).toList()),
                new Table(title + " · 구간별 상세", List.of("점수 구간", "인원", "비율"), bands.stream()
                        .map(band -> List.of(band.range(), Integer.toString(band.count()),
                                String.format(Locale.ROOT, "%.1f%%", band.percentage()))).toList()));
    }

    private static String withCondition(String title, SemanticQuery query) {
        return switch (query) {
            case SemanticQuery.ExamStatistics exam when exam.scorePredicate() != null ->
                    title + " · " + exam.scorePredicate().value() + "점 미만";
            case SemanticQuery.QnaUnanswered qna when qna.minAgeHours() != null ->
                    title + " · " + qna.minAgeHours() + "시간 초과";
            default -> title;
        };
    }

    private static List<ChatbotVisual> gradeTable(String title, Integer scale, boolean hypothetical,
            boolean truncated, List<GradeRow> grades) {
        String caption = title + (scale == null ? "" : " · " + scale + "등급제")
                + (hypothetical ? " · 가상 계산" : "") + (truncated ? " · 조회 범위 일부" : "");
        return table(caption, List.of("점수", "등급", "인원"), grades.stream().map(row ->
                List.of(row.score() + "점", row.grade() + "등급", row.resultCount() + "명")).toList());
    }

    private static List<ChatbotVisual> passRate(String title, ExamPassRateCoverageEvidence stats) {
        long total = stats.resultCount();
        long passed = stats.passingCount();
        return List.of(
                new Metrics(title, List.of(new Metric("공식 응시 결과", total + "건"),
                        new Metric("합격", passed + "건"), new Metric("합격률", percentage(passed, total)))),
                new BarChart(title + " · 공식 결과별 집계", "건",
                        List.of(new Point("합격", passed), new Point("불합격", total - passed))));
    }

    private static List<ChatbotVisual> examRegistration(String title, ExamRegistrationEvidence stats) {
        return List.of(new Metrics(title + (stats.truncated() ? " · 확인한 범위" : ""), List.of(
                new Metric("등록 확인 · 시험 미연결", stats.registeredButUnlinked() + "명"),
                new Metric("등록 일치 없음", stats.noRegistrationMatch() + "명"),
                new Metric("확인 불가", stats.uncertain() + "명"))));
    }

    private static List<ChatbotVisual> examQnaOverview(String title, ExamQnaOverviewEvidence stats) {
        var unanswered = new Metrics(title, List.of(new Metric("미답변 질문", stats.unansweredQnaCount() + "건")));
        return switch (stats.examOutcome()) {
            case AVAILABLE, NO_RESULTS -> List.of(new Metrics(stats.examName() + " · 시험 통계", List.of(
                    new Metric("공식 응시 결과", stats.officialResultCount() + "건"),
                    new Metric("평균 점수", stats.averageScore() == null ? "산출 불가" : stats.averageScore() + "점"))), unanswered);
            case AMBIGUOUS, NOT_FOUND -> List.of(unanswered);
        };
    }

    private static List<ChatbotVisual> omrJob(String title, OmrJobEvidence job) {
        String state = switch (job.state()) {
            case PENDING -> "대기";
            case PROCESSING -> "진행 중";
            case COMPLETED -> "완료";
            case FAILED -> "실패";
        };
        var visuals = new ArrayList<ChatbotVisual>();
        visuals.add(new Metrics(title, List.of(new Metric("상태", state), new Metric("전체 답안지", job.total() + "장"),
                new Metric("성공", job.succeeded() + "장"), new Metric("실패", job.failed() + "장"),
                new Metric("저장된 공식 성적", job.saved() + "건"))));
        addProgress(visuals, title + " · 처리한 답안지", "장", job.processed(), job.total());
        return visuals;
    }

    private static List<ChatbotVisual> withdrawals(String title, StudentWithdrawals history) {
        var events = history.withdrawals();
        String label = history.fullMonthCovered() && !history.truncated() ? "퇴원 기록" : "확인한 퇴원 기록";
        var metrics = new Metrics(title, List.of(new Metric(label, events.size() + "건")));
        return withTable(metrics, label, List.of("학생", "퇴원 시각 (KST)"), events.stream()
                .map(event -> List.of(Objects.toString(event.studentName(), "이름 확인 불가"), KST.format(event.withdrawnAt())))
                .toList());
    }

    private static List<ChatbotVisual> submissions(String title, long total, long submitted, List<String> unsubmitted) {
        var visuals = new ArrayList<ChatbotVisual>();
        visuals.add(new Metrics(title, List.of(new Metric("대상", total + "명"),
                new Metric("제출", submitted + "명"), new Metric("미제출", (total - submitted) + "명"),
                new Metric("제출률", percentage(submitted, total)))));
        addProgress(visuals, title + " · 과제 제출", "명", submitted, total);
        visuals.addAll(names(title + " · 미제출자", "학생", unsubmitted));
        return visuals;
    }

    private static void addProgress(List<ChatbotVisual> visuals, String title, String unit, long value, long total) {
        if (total > 0 && value >= 0 && value <= total) visuals.add(new Progress(title, unit, value, total));
    }

    private static String percentage(long value, long total) {
        return total == 0 ? "산출 불가" : String.format(Locale.ROOT, "%.1f%%", 100.0 * value / total);
    }

    private static String scoreLabel(Integer score) {
        return score == null ? "—" : score + "점";
    }

    private static List<ChatbotVisual> names(String title, String column, List<String> values) {
        return table(title, List.of(column), nameRows(values));
    }

    private static List<List<String>> nameRows(List<String> values) {
        return values.stream().map(value -> List.of(Objects.toString(value, "이름 확인 불가"))).toList();
    }

    private static List<ChatbotVisual> withTable(Metrics metrics, String title, List<String> columns, List<List<String>> rows) {
        if (rows.isEmpty()) return List.of(metrics);
        return List.of(metrics, boundedTable(title, columns, rows));
    }

    private static List<ChatbotVisual> table(String title, List<String> columns, List<List<String>> rows) {
        return rows.isEmpty() ? List.of() : List.of(boundedTable(title, columns, rows));
    }

    private static Table boundedTable(String title, List<String> columns, List<List<String>> rows) {
        String caption = rows.size() > DISPLAY_ROWS ? title + " · 처음 " + DISPLAY_ROWS + "개" : title;
        return new Table(caption, columns, rows.stream().limit(DISPLAY_ROWS).toList());
    }
}
