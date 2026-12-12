package com.lumie.exam.application.dto.response;

import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.vo.OmrGradingStatus;
import com.lumie.exam.domain.vo.OmrReconciliationStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * Queue-safe OMR submission summary. Deliberately excludes score and per-question results so
 * unmatched submissions cannot be used to inspect graded answers before an official result exists.
 */
public record OmrReconciliationQueueItemResponse(
        Long id,
        Long examId,
        Long jobId,
        Integer imageIndex,
        @Schema(nullable = true) Long matchedStudentId,
        @Schema(nullable = true) String matchedStudentName,
        @Schema(nullable = true) String phoneNumber,
        OmrGradingStatus gradingStatus,
        @Schema(nullable = true) OmrReconciliationStatus reconciliationStatus,
        @Schema(nullable = true) String reconciliationReason,
        boolean hasOmrImage,
        Instant createdAt
) {
    public static OmrReconciliationQueueItemResponse from(OmrSubmission submission, String studentName) {
        return new OmrReconciliationQueueItemResponse(
                submission.getId(),
                submission.getExam().getId(),
                submission.getJobId(),
                submission.getImageIndex(),
                submission.getMatchedStudentId(),
                studentName,
                submission.getEffectivePhoneNumber(),
                submission.getGradingStatus(),
                submission.getReconciliationStatus(),
                submission.getReconciliationReason(),
                submission.getOmrImageKey() != null,
                submission.getCreatedAt()
        );
    }
}
