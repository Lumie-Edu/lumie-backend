package com.lumie.exam.application.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.entity.OmrSubmissionQuestion;
import com.lumie.exam.domain.vo.OmrGradingStatus;
import com.lumie.exam.domain.vo.OmrReconciliationStatus;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/**
 * OMR job submission response. Scores and answer details are present only after the submission
 * has been projected as an official student result.
 */
public record OmrJobSubmissionResponse(
        Long id,
        Long examId,
        Long jobId,
        Integer imageIndex,
        @Schema(nullable = true) String phoneNumber,
        @Schema(nullable = true) String ocrPhoneNumber,
        @Schema(nullable = true) String reconciliationPhoneNumber,
        @Schema(nullable = true) Long matchedStudentId,
        @Schema(nullable = true) String matchedStudentName,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED) Integer score,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED) Integer grade,
        OmrGradingStatus gradingStatus,
        @Schema(nullable = true) OmrReconciliationStatus reconciliationStatus,
        @Schema(nullable = true) String reconciliationReason,
        boolean hasOmrImage,
        boolean isOfficial,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @ArraySchema(
                arraySchema = @Schema(nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED),
                schema = @Schema(implementation = Question.class)
        ) List<Question> questions,
        Instant createdAt
) {
    public static OmrJobSubmissionResponse from(OmrSubmission submission, String studentName, boolean official) {
        return new OmrJobSubmissionResponse(
                submission.getId(),
                submission.getExam().getId(),
                submission.getJobId(),
                submission.getImageIndex(),
                submission.getEffectivePhoneNumber(),
                submission.getOcrPhoneNumber(),
                submission.getReconciliationPhoneNumber(),
                submission.getMatchedStudentId(),
                studentName,
                official ? submission.getTotalScore() : null,
                official && !submission.getExam().isPassFail() ? submission.getGrade() : null,
                submission.getGradingStatus(),
                submission.getReconciliationStatus(),
                submission.getReconciliationReason(),
                submission.getOmrImageKey() != null,
                official,
                official ? submission.getQuestions().stream().map(Question::from).toList() : null,
                submission.getCreatedAt()
        );
    }

    public record Question(
            Integer questionNumber,
            @Schema(nullable = true) String studentAnswer,
            @Schema(nullable = true) String correctAnswer,
            Integer maxScore,
            Integer earnedScore,
            @Schema(nullable = true) String questionType
    ) {
        static Question from(OmrSubmissionQuestion question) {
            return new Question(
                    question.getQuestionNumber(), question.getStudentAnswer(), question.getCorrectAnswer(),
                    question.getMaxScore(), question.getEarnedScore(), question.getQuestionType());
        }
    }
}
