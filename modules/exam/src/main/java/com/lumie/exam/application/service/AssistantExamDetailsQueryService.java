package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamAssistantService.*;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort.GradingSettings;
import com.lumie.exam.domain.entity.ExamResult;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AssistantExamDetailsQueryService {
    private static final int MAX_GRADE_ROWS = 100;
    private final ExamAssistantDetailsPort port;
    private final GradeCalculator calculator;

    public List<ExamReference> findPurposeExams(String name, ExamPurpose purpose) {
        requireTenant();
        if (name == null || name.isBlank() || name.length() > 200 || purpose == null) throw invalidInput();
        return port.findPurposeExams(name.strip(), purpose);
    }

    public List<UnlinkedResultIdentity> unlinkedResultIdentities(long examId, int limit) {
        requireTenant();
        if (examId < 1 || limit < 1 || limit > 1001) throw invalidInput();
        return port.unlinkedResultIdentities(examId, limit);
    }

    public Optional<ExamReference> purposeExam(long examId, ExamPurpose purpose) {
        requireTenant();
        if (purpose == null) throw invalidInput();
        return port.purposeExam(examId, purpose);
    }

    public Optional<GradeProjection> gradeProjection(long examId, GradeMode mode, Integer scale,
            Integer score, Integer assertedMaximum) {
        requireTenant();
        if ((scale != null && scale != 5 && scale != 9) || (score != null && score < 0)
                || (assertedMaximum != null && assertedMaximum < 1)) throw invalidInput();
        return port.gradingSettings(examId)
                .map(settings -> projectGrades(examId, settings, mode, scale, score, assertedMaximum));
    }

    public Optional<GradeProjection> classRelativeGradeProjection(long examId, int scale, List<Long> classStudentIds) {
        requireTenant();
        if (examId < 1 || (scale != 5 && scale != 9)) throw invalidInput();
        return port.gradingSettings(examId).map(settings -> {
            if (settings.category() != ExamCategory.GRADED) {
                return new GradeProjection(GradeOutcome.NOT_GRADED, null, null, null, null, false, false, List.of());
            }
            boolean hypothetical = settings.mode() != GradingType.RELATIVE
                    || settings.scale() != (scale == 5 ? GradeScale.FIVE_GRADE : GradeScale.NINE_GRADE);
            var scores = classStudentIds.isEmpty() ? List.<ExamAssistantDetailsPort.RankedClassScore>of()
                    : port.rankedClassScores(examId, classStudentIds, MAX_GRADE_ROWS + 1);
            var rows = scores.stream().limit(MAX_GRADE_ROWS)
                    .map(row -> new GradeRow(row.score(),
                            grade(GradeMode.RELATIVE, scale, row.score(), row.higher(), row.total()), row.classCount()))
                    .toList();
            return new GradeProjection(GradeOutcome.AVAILABLE, GradeMode.RELATIVE, scale, null, null,
                    hypothetical, scores.size() > MAX_GRADE_ROWS, rows);
        });
    }

    public Optional<Integer> officialLinkedScore(long examId, long studentId, long resultId) {
        requireTenant();
        return port.officialLinkedScore(examId, studentId, resultId);
    }

    public OfficialAverage officialAverage(long examId) {
        requireTenant();
        return port.officialAverage(examId);
    }

    public Optional<PassRateSummary> officialPassRate(long examId) {
        requireTenant();
        return port.passSettings(examId).map(settings -> {
            if (settings.category() != ExamCategory.PASS_FAIL) {
                return new PassRateSummary(PassRateOutcome.NOT_PASS_FAIL, 0, 0);
            }
            if (settings.passScore() == null) return new PassRateSummary(PassRateOutcome.NO_THRESHOLD, 0, 0);
            var counts = port.passRateCounts(examId, settings.passScore());
            return new PassRateSummary(counts.resultCount() == 0 ? PassRateOutcome.NO_RESULTS : PassRateOutcome.AVAILABLE,
                    counts.resultCount(), counts.passingCount());
        });
    }

    public Optional<PassStatus> passStatus(long examId, int score) {
        requireTenant();
        if (score < 0) throw invalidInput();
        return port.passSettings(examId).map(settings -> {
            if (settings.category() != ExamCategory.PASS_FAIL) {
                return new PassStatus(PassOutcome.NOT_PASS_FAIL, score, null, 0);
            }
            long matchCount = port.exactScoreCount(examId, score);
            Integer threshold = settings.passScore();
            if (matchCount == 0) return new PassStatus(PassOutcome.NO_MATCH, score, threshold, 0);
            if (threshold == null) {
                return new PassStatus(PassOutcome.NO_RECORDED_THRESHOLD, score, null, matchCount);
            }
            return new PassStatus(Boolean.TRUE.equals(ExamResult.passStatus(settings.category(), threshold, score))
                            ? PassOutcome.PASSED : PassOutcome.FAILED,
                    score, threshold, matchCount);
        });
    }

    public boolean omrJobExists(long jobId) {
        requireTenant();
        return port.omrJobExists(jobId);
    }

    public Optional<OmrStatus> omrStatus(long jobId) {
        requireTenant();
        return port.omrStatus(jobId);
    }

    public boolean reportJobExists(long jobId) {
        requireTenant();
        return port.reportJobExists(jobId);
    }

    public Optional<ReportArchive> reportArchive(long jobId) {
        requireTenant();
        return port.reportArchive(jobId);
    }

    private GradeProjection projectGrades(long examId, GradingSettings settings, GradeMode requestedMode,
            Integer requestedScale, Integer score, Integer assertedMaximum) {
        if (settings.category() != ExamCategory.GRADED) {
            return new GradeProjection(GradeOutcome.NOT_GRADED, null, null, null, null, false, false, List.of());
        }
        var actualMode = settings.mode() == GradingType.RELATIVE ? GradeMode.RELATIVE : GradeMode.ABSOLUTE;
        var mode = requestedMode == null ? actualMode : requestedMode;
        int actualScale = settings.scale() == GradeScale.FIVE_GRADE ? 5 : 9;
        int scale = requestedScale == null ? actualScale : requestedScale;
        boolean hypothetical = mode != actualMode || scale != actualScale;
        Integer maximum = assertedMaximum == null ? null : port.maximumScore(examId);
        if (maximum != null && !maximum.equals(assertedMaximum)) {
            return new GradeProjection(GradeOutcome.MAXIMUM_MISMATCH, mode, scale, maximum, null, hypothetical, false, List.of());
        }
        if (score != null) {
            var rank = port.scoreRank(examId, score);
            List<GradeRow> values = rank.equal() == 0 ? List.of() : List.of(
                    new GradeRow(score, grade(mode, scale, score, rank.higher(), rank.total()), rank.equal()));
            Integer betterGradeMinimum = null;
            if (mode == GradeMode.ABSOLUTE && !values.isEmpty() && values.getFirst().grade() > 1) {
                betterGradeMinimum = calculator.calculateCutoffScore(values.getFirst().grade() - 1, List.of(),
                        GradingType.ABSOLUTE, scale == 5 ? GradeScale.FIVE_GRADE : GradeScale.NINE_GRADE);
            }
            return new GradeProjection(GradeOutcome.AVAILABLE, mode, scale, maximum, betterGradeMinimum,
                    hypothetical, false, values);
        }
        var distribution = port.scoreDistribution(examId, MAX_GRADE_ROWS + 1);
        long total = distribution.total();
        var values = new ArrayList<GradeRow>(Math.min(MAX_GRADE_ROWS, distribution.scores().size()));
        long higher = 0;
        for (var entry : distribution.scores()) {
            if (values.size() == MAX_GRADE_ROWS) break;
            values.add(new GradeRow(entry.score(), grade(mode, scale, entry.score(), higher, total), entry.count()));
            higher += entry.count();
        }
        return new GradeProjection(GradeOutcome.AVAILABLE, mode, scale, maximum, null, hypothetical,
                distribution.scores().size() > MAX_GRADE_ROWS, values);
    }

    private int grade(GradeMode mode, int numericScale, int score, long higher, long total) {
        var scale = numericScale == 5 ? GradeScale.FIVE_GRADE : GradeScale.NINE_GRADE;
        return mode == GradeMode.RELATIVE
                ? calculator.calculateRelativeGrade(higher, total, scale)
                : calculator.calculateGradeForScore(score, List.of(), GradingType.ABSOLUTE, scale);
    }

    private static void requireTenant() {
        TenantContextHolder.getRequiredTenantId();
    }

    private static BusinessException invalidInput() {
        return new BusinessException(CommonErrorCode.INVALID_INPUT);
    }
}
