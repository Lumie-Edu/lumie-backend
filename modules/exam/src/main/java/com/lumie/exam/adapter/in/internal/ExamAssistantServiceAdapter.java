package com.lumie.exam.adapter.in.internal;

import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.application.service.AssistantExamDetailsQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class ExamAssistantServiceAdapter implements ExamAssistantService {
    private final AssistantExamDetailsQueryService exams;

    @Override public List<ExamReference> findPurposeExams(String exactName, ExamPurpose purpose) {
        return exams.findPurposeExams(exactName, purpose);
    }
    @Override public List<UnlinkedResultIdentity> unlinkedResultIdentities(long examId, int limit) {
        return exams.unlinkedResultIdentities(examId, limit);
    }

    @Override public Optional<ExamReference> purposeExam(long examId, ExamPurpose purpose) {
        return exams.purposeExam(examId, purpose);
    }
    @Override public Optional<GradeProjection> gradeProjection(long examId, GradeMode mode, Integer scale,
            Integer score, Integer assertedMaximum) {
        return exams.gradeProjection(examId, mode, scale, score, assertedMaximum);
    }
    @Override public Optional<GradeProjection> classRelativeGradeProjection(long examId, int scale, List<Long> classStudentIds) {
        return exams.classRelativeGradeProjection(examId, scale, classStudentIds);
    }

    @Override public Optional<Integer> officialLinkedScore(long examId, long studentId, long resultId) {
        return exams.officialLinkedScore(examId, studentId, resultId);
    }

    @Override public OfficialAverage officialAverage(long examId) {
        return exams.officialAverage(examId);
    }

    @Override public Optional<PassRateSummary> officialPassRate(long examId) {
        return exams.officialPassRate(examId);
    }

    @Override public Optional<PassStatus> passStatus(long examId, int score) {
        return exams.passStatus(examId, score);
    }
    @Override public boolean omrJobExists(long jobId) {
        return exams.omrJobExists(jobId);
    }
    @Override public Optional<OmrStatus> omrStatus(long jobId) {
        return exams.omrStatus(jobId);
    }
    @Override public boolean reportJobExists(long jobId) {
        return exams.reportJobExists(jobId);
    }
    @Override public Optional<ReportArchive> reportArchive(long jobId) {
        return exams.reportArchive(jobId);
    }
}
