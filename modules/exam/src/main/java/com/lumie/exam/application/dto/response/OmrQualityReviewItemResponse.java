package com.lumie.exam.application.dto.response;

import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.vo.OmrQualityReviewStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record OmrQualityReviewItemResponse(
        Long submissionId,
        Long examId,
        String examName,
        Integer imageIndex,
        @Schema(nullable = true) OmrQualityReviewStatus status,
        @Schema(nullable = true) Instant reviewedAt,
        Instant submittedAt
) {
    public static OmrQualityReviewItemResponse from(OmrSubmission submission) {
        return new OmrQualityReviewItemResponse(
                submission.getId(), submission.getExam().getId(), submission.getExam().getName(),
                submission.getImageIndex(), submission.getQualityReviewStatus(),
                submission.getQualityReviewedAt(), submission.getCreatedAt());
    }
}
