package com.lumie.exam.adapter.out.persistence;

import com.lumie.exam.api.ExamAssistantService.*;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort.RankedClassScore;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort.PassRateCounts;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.domain.vo.ExamSource;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
class ExamAssistantDetailsPersistenceAdapter implements ExamAssistantDetailsPort {
    private final ExamAssistantJpaRepository repository;
    private final ExamResultPersistencePort officialResults;

    @Override public List<UnlinkedResultIdentity> unlinkedResultIdentities(long examId, int limit) {
        return repository.unlinkedResultIdentities(examId, limit).stream()
                .map(row -> new UnlinkedResultIdentity(row.getPhone(), row.getStudentDeleted())).toList();
    }

    @Override public List<ExamReference> findPurposeExams(String name, ExamPurpose purpose) {
        return repository.findPurposeExams(name, purpose.name()).stream()
                .map(row -> new ExamReference(row.getId(), row.getName(), ExamPurpose.valueOf(row.getSource())))
                .toList();
    }

    @Override public Optional<ExamReference> purposeExam(long id, ExamPurpose purpose) {
        return repository.purposeExam(id, ExamSource.valueOf(purpose.name()))
                .map(row -> new ExamReference(row.getId(), row.getName(), ExamPurpose.valueOf(row.getSource().name())));
    }

    @Override public Optional<GradingSettings> gradingSettings(long examId) {
        return repository.gradingSettings(examId).map(row -> new GradingSettings(row.getCategory(), row.getMode(), row.getScale()));
    }

    @Override public List<Long> reportStudentIds(long examId, int limit) {
        return repository.reportStudentIds(examId, limit);
    }

    @Override public Optional<Integer> officialLinkedScore(long examId, long studentId, long resultId) {
        return repository.officialLinkedScore(examId, studentId, resultId);
    }

    @Override public OfficialAverage officialAverage(long examId) {
        var row = repository.officialAverage(examId);
        return new OfficialAverage(row.getResultCount(), row.getAverageScore());
    }

    @Override public PassRateCounts passRateCounts(long examId, int passScore) {
        var counts = repository.passRateCounts(examId, passScore);
        return new PassRateCounts(counts.getResultCount(), counts.getPassingCount());
    }

    @Override public Optional<PassSettings> passSettings(long examId) {
        return repository.passSettings(examId).map(row -> new PassSettings(row.getCategory(), row.getPassScore()));
    }

    @Override public int maximumScore(long examId) {
        return repository.maximumScore(examId);
    }

    @Override public ScoreDistribution scoreDistribution(long examId, int limit) {
        var distribution = repository.scoreDistribution(examId, limit);
        return new ScoreDistribution(distribution.stream().map(row -> new ScoreCount(row.getScore(), row.getScoreCount())).toList(),
                distribution.isEmpty() ? 0 : distribution.getFirst().getTotal());
    }

    @Override public List<RankedClassScore> rankedClassScores(long examId, List<Long> classStudentIds, int limit) {
        return repository.rankedClassScores(examId, classStudentIds, limit).stream()
                .map(row -> new RankedClassScore(row.getScore(), row.getClassCount(), row.getTotal(), row.getHigher()))
                .toList();
    }

    @Override public ScoreRank scoreRank(long examId, int score) {
        var row = repository.scoreRank(examId, score);
        return new ScoreRank(row.getTotal(), row.getHigher(), row.getEqual());
    }

    @Override public long exactScoreCount(long examId, int score) {
        return repository.exactScoreCount(examId, score);
    }

    @Override public boolean omrJobExists(long jobId) {
        return repository.omrJobExists(jobId);
    }

    @Override public Optional<OmrStatus> omrStatus(long jobId) {
        return repository.omrStatus(jobId).map(row -> new OmrStatus(row.getJobId(), JobState.valueOf(row.getState().name()),
                row.getTotal(), row.getProcessed(), row.getSucceeded(), row.getFailed(), officialResults.countOfficializedByJobId(jobId)));
    }

    @Override public boolean reportJobExists(long jobId) {
        return repository.reportJobExists(jobId);
    }

    @Override public Optional<ReportArchive> reportArchive(long jobId) {
        return repository.reportArchive(jobId).map(row -> new ReportArchive(row.getJobId(), row.getExamId(),
                JobState.valueOf(row.getState().name()), row.getArchiveStored(), row.getExpiresAt()));
    }
}
