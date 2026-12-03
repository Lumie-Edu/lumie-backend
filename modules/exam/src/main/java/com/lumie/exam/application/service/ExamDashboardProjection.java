package com.lumie.exam.application.service;

import com.lumie.exam.application.dto.response.statistics.DashboardStatisticsResponse;
import com.lumie.exam.application.port.out.ExamResultPersistencePort.GradeBucketRow;
import com.lumie.exam.application.port.out.ExamResultPersistencePort.QuestionChoiceCountRow;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.vo.GradeScale;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Projects database counts into the cross-exam dashboard. */
final class ExamDashboardProjection {

    private static final int MIN_ATTEMPTS_FOR_TOP_INCORRECT = 5;
    private static final int TOP_INCORRECT_LIMIT = 10;

    private ExamDashboardProjection() {
    }

    static DashboardStatisticsResponse from(List<Exam> exams, long totalResults, long scoreSum,
                                            List<GradeBucketRow> gradeRows,
                                            List<QuestionChoiceCountRow> questionRows) {
        int totalExams = exams.size();
        double overallAverage = (double) scoreSum / totalResults;

        Map<Long, Exam> examById = exams.stream()
                .collect(Collectors.toMap(Exam::getId, e -> e));

        // Grade buckets, routed by each exam's scale.
        Map<Integer, Integer> fiveBuckets = new HashMap<>();
        Map<Integer, Integer> nineBuckets = new HashMap<>();
        for (GradeBucketRow row : gradeRows) {
            if (row.getGrade() == null || row.getCnt() == null) continue;
            if (GradeScale.FIVE_GRADE.name().equals(row.getGradeScale())) {
                fiveBuckets.merge(row.getGrade(), row.getCnt(), Integer::sum);
            } else if (GradeScale.NINE_GRADE.name().equals(row.getGradeScale())) {
                nineBuckets.merge(row.getGrade(), row.getCnt(), Integer::sum);
            }
        }

        // Type accuracy + per-question incorrect distribution, from the compact
        // (examId, questionNumber, selectedChoice, isCorrect) counts.
        Map<String, int[]> typeStats = new HashMap<>();              // type -> [correct, total] (same as calculateExamTypeAccuracy)
        Map<String, QuestionErrorInfo> questionErrors = new HashMap<>();
        for (QuestionChoiceCountRow row : questionRows) {
            Exam exam = examById.get(row.getExamId());
            if (exam == null) continue;
            int qNum = row.getQuestionNumber();
            int cnt = row.getCnt() != null ? row.getCnt() : 0;
            boolean correct = Boolean.TRUE.equals(row.getCorrect());

            String type = exam.getQuestionType(qNum);
            if (type != null) {
                int[] t = typeStats.computeIfAbsent(type, k -> new int[]{0, 0});
                t[1] += cnt;                 // total
                if (correct) t[0] += cnt;    // correct
            }

            QuestionErrorInfo info = questionErrors.computeIfAbsent(
                    exam.getId() + "-" + qNum, k -> new QuestionErrorInfo(exam, qNum));
            info.totalAttempts += cnt;
            if (!correct) {
                info.incorrectCount += cnt;
                String choice = row.getSelectedChoice();
                if (choice != null) {
                    info.wrongChoices.merge(choice, cnt, Integer::sum);
                }
            }
        }

        List<DashboardStatisticsResponse.TypeAccuracy> typeAccuracyList = typeStats.entrySet().stream()
                .map(entry -> {
                    int correct = entry.getValue()[0];
                    int total = entry.getValue()[1];
                    double accuracy = total > 0 ? (double) correct / total * 100 : 0;
                    return new DashboardStatisticsResponse.TypeAccuracy(
                            entry.getKey(), total, correct, round1(accuracy));
                })
                .sorted((a, b) -> Double.compare(b.accuracyRate(), a.accuracyRate()))
                .toList();

        List<DashboardStatisticsResponse.TopIncorrectQuestion> topIncorrect = questionErrors.values().stream()
                .filter(info -> info.totalAttempts >= MIN_ATTEMPTS_FOR_TOP_INCORRECT)
                .sorted((a, b) -> Double.compare(
                        (double) b.incorrectCount / b.totalAttempts,
                        (double) a.incorrectCount / a.totalAttempts))
                .limit(TOP_INCORRECT_LIMIT)
                .map(info -> {
                    double incorrectRate = (double) info.incorrectCount / info.totalAttempts * 100;
                    String topWrongChoice = info.wrongChoices.entrySet().stream()
                            .max(Map.Entry.comparingByValue())
                            .map(Map.Entry::getKey)
                            .orElse("-");
                    int topWrongCount = info.wrongChoices.getOrDefault(topWrongChoice, 0);
                    double topWrongRate = info.incorrectCount > 0
                            ? (double) topWrongCount / info.incorrectCount * 100 : 0;
                    return new DashboardStatisticsResponse.TopIncorrectQuestion(
                            info.exam.getId(), info.exam.getName(), info.questionNumber,
                            info.exam.getQuestionType(info.questionNumber),
                            info.exam.getCorrectAnswerForQuestion(info.questionNumber),
                            info.totalAttempts, info.incorrectCount, round1(incorrectRate),
                            topWrongChoice, round1(topWrongRate));
                })
                .toList();

        DashboardStatisticsResponse.GradeDistributionByScale gradeDistribution =
                new DashboardStatisticsResponse.GradeDistributionByScale(
                        buildDashboardGradeBuckets(fiveBuckets, 5),
                        buildDashboardGradeBuckets(nineBuckets, 9));

        return new DashboardStatisticsResponse(
                totalExams, (int) totalResults, round1(overallAverage),
                typeAccuracyList, topIncorrect, gradeDistribution);
    }

    static DashboardStatisticsResponse emptyDashboard(int totalExams) {
        return new DashboardStatisticsResponse(
                totalExams, 0, 0.0,
                Collections.emptyList(), Collections.emptyList(),
                new DashboardStatisticsResponse.GradeDistributionByScale(
                        buildDashboardGradeBuckets(Collections.emptyMap(), 5),
                        buildDashboardGradeBuckets(Collections.emptyMap(), 9)));
    }

    private static double round1(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private static class QuestionErrorInfo {
        final Exam exam;
        final int questionNumber;
        int totalAttempts = 0;
        int incorrectCount = 0;
        final Map<String, Integer> wrongChoices = new HashMap<>();

        QuestionErrorInfo(Exam exam, int questionNumber) {
            this.exam = exam;
            this.questionNumber = questionNumber;
        }
    }

    private static List<DashboardStatisticsResponse.GradeBucket> buildDashboardGradeBuckets(
            Map<Integer, Integer> counts, int maxGrade) {
        int total = counts.values().stream().mapToInt(Integer::intValue).sum();
        List<DashboardStatisticsResponse.GradeBucket> buckets = new ArrayList<>(maxGrade);
        for (int grade = 1; grade <= maxGrade; grade++) {
            int count = counts.getOrDefault(grade, 0);
            double pct = total > 0 ? Math.round((double) count / total * 1000) / 10.0 : 0.0;
            buckets.add(new DashboardStatisticsResponse.GradeBucket(grade, count, pct));
        }
        return buckets;
    }

}
