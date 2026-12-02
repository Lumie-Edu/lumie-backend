package com.lumie.exam.application.port.out;

import com.lumie.exam.api.ExamAssistantService.*;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;

import java.util.List;
import java.util.Optional;

/** Tenant-scoped projections for Exam assistant evidence. */
public interface ExamAssistantDetailsPort {
    List<ExamReference> findPurposeExams(String name, ExamPurpose purpose);
    List<UnlinkedResultIdentity> unlinkedResultIdentities(long examId, int limit);
    Optional<ExamReference> purposeExam(long id, ExamPurpose purpose);
    Optional<GradingSettings> gradingSettings(long examId);
    List<RankedClassScore> rankedClassScores(long examId, List<Long> classStudentIds, int limit);

    record RankedClassScore(int score, long classCount, long total, long higher) {}
    Optional<PassSettings> passSettings(long examId);
    OfficialAverage officialAverage(long examId);
    List<Long> reportStudentIds(long examId, int limit);
    Optional<Integer> officialLinkedScore(long examId, long studentId, long resultId);
    PassRateCounts passRateCounts(long examId, int passScore);
    record PassRateCounts(long resultCount, long passingCount) {}
    int maximumScore(long examId);
    ScoreDistribution scoreDistribution(long examId, int limit);
    ScoreRank scoreRank(long examId, int score);
    long exactScoreCount(long examId, int score);
    boolean omrJobExists(long jobId);
    Optional<OmrStatus> omrStatus(long jobId);
    boolean reportJobExists(long jobId);
    Optional<ReportArchive> reportArchive(long jobId);

    record GradingSettings(ExamCategory category, GradingType mode, GradeScale scale) {}
    record PassSettings(ExamCategory category, Integer passScore) {}
    record ScoreDistribution(List<ScoreCount> scores, long total) {
        public ScoreDistribution { scores = List.copyOf(scores); }
    }
    record ScoreRank(long total, long higher, long equal) {}
}
