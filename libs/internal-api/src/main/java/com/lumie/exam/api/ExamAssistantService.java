package com.lumie.exam.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Read-only Exam evidence inside the authenticated tenant. Actor authorization belongs to the caller. */
public interface ExamAssistantService {
    List<ExamReference> findPurposeExams(String exactName, ExamPurpose purpose);
    Optional<ExamReference> purposeExam(long examId, ExamPurpose purpose);
    Optional<GradeProjection> gradeProjection(long examId, GradeMode mode, Integer scale, Integer score, Integer assertedMaximum);
    /** Rank against all official results. Return score groups for the supplied class population only. */
    Optional<GradeProjection> classRelativeGradeProjection(long examId, int scale, List<Long> classStudentIds);

    Optional<PassStatus> passStatus(long examId, int score);
    Optional<PassRateSummary> officialPassRate(long examId);
    OfficialAverage officialAverage(long examId);

    record OfficialAverage(long resultCount, java.math.BigDecimal averageScore) {}

    /** Score for the exact official result only if the linked exam and student also match. */
    Optional<Integer> officialLinkedScore(long examId, long studentId, long resultId);

    /** Exam-owned identifiers for official results without a linked Student ID. */
    List<UnlinkedResultIdentity> unlinkedResultIdentities(long examId, int limit);
    boolean omrJobExists(long jobId);
    Optional<OmrStatus> omrStatus(long jobId);
    boolean reportJobExists(long jobId);
    Optional<ReportArchive> reportArchive(long jobId);

    enum ExamPurpose { EXAM_MANAGEMENT, ASSIGNMENT }
    enum GradeMode { ABSOLUTE, RELATIVE }
    enum GradeOutcome { AVAILABLE, NOT_GRADED, MAXIMUM_MISMATCH }
    enum PassOutcome { PASSED, FAILED, NO_MATCH, NO_RECORDED_THRESHOLD, NOT_PASS_FAIL }
    enum JobState { PENDING, PROCESSING, COMPLETED, FAILED }

    record UnlinkedResultIdentity(String phone, boolean studentDeleted) {
        @Override public String toString() {
            return "UnlinkedResultIdentity[studentDeleted=" + studentDeleted + "]";
        }
    }

    record ExamReference(long id, String name, ExamPurpose purpose) {}
    record ScoreCount(int score, long count) {}
    record GradeRow(int score, int grade, long resultCount) {}
    record GradeProjection(GradeOutcome outcome, GradeMode mode, Integer scale, Integer maximumScore,
            Integer betterGradeMinimum, boolean hypothetical, boolean truncated, List<GradeRow> rows) {
        public GradeProjection { rows = List.copyOf(rows); }
    }
    enum PassRateOutcome { AVAILABLE, NOT_PASS_FAIL, NO_THRESHOLD, NO_RESULTS }
    record PassRateSummary(PassRateOutcome outcome, long resultCount, long passingCount) {}
    record PassStatus(PassOutcome outcome, int score, Integer threshold, long matchingResultCount) {}
    record OmrStatus(long jobId, JobState state, int total, int processed, int succeeded, int failed, int saved) {}
    record ReportArchive(long jobId, long examId, JobState state, boolean archiveStored, Instant expiresAt) {
        public boolean availableAt(Instant now) {
            return state == JobState.COMPLETED && archiveStored && expiresAt != null && expiresAt.isAfter(now);
        }
    }
}
