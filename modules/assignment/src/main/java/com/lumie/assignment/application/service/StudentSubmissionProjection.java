package com.lumie.assignment.application.service;

import com.lumie.assignment.application.dto.response.AssignmentQuestionResultResponse;
import com.lumie.assignment.application.dto.response.SubmissionResponse;
import com.lumie.assignment.domain.entity.Assignment;
import com.lumie.assignment.domain.entity.AssignmentSubmission;
import com.lumie.exam.api.ExamService;
import java.util.List;

/** Applies the same student disclosure policy when reading or submitting assignments. */
final class StudentSubmissionProjection {

    private StudentSubmissionProjection() {
    }

    static SubmissionResponse response(Assignment assignment, AssignmentSubmission submission,
                                       SubmissionResponse current) {
        return new SubmissionResponse(
                submission.getId(),
                submission.getAssignmentId(),
                submission.getStudentId(),
                submission.getContent(),
                submission.getAttachments(),
                current.answers(),
                submission.getExamResultId(),
                assignment.isShowScore() ? current.score() : null,
                assignment.isShowPassFail() ? current.passed() : null,
                assignment.isShowGrade() ? current.gradeValue() : null,
                submission.getFeedback(),
                submission.getSubmittedAt(),
                submission.getGradedAt(),
                submission.getStatus(),
                submission.getCreatedAt(),
                submission.getUpdatedAt()
        );
    }

    static List<AssignmentQuestionResultResponse> questionResults(
            Assignment assignment, List<ExamService.QuestionGradeData> questionResults) {
        if (!assignment.isShowQuestionResults()) {
            return List.of();
        }
        return questionResults.stream()
                .map(question -> new AssignmentQuestionResultResponse(
                        question.questionNumber(),
                        question.selectedChoice(),
                        question.correct(),
                        question.questionType(),
                        assignment.isShowScore() ? question.earnedScore() : null,
                        assignment.isShowScore() ? question.score() : null,
                        assignment.isShowCorrectAnswers() ? question.correctAnswer() : null
                ))
                .toList();
    }

}
