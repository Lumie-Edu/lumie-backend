package com.lumie.assignment.application.dto.response;

import com.lumie.exam.api.ExamService;
import io.swagger.v3.oas.annotations.media.Schema;

public record AssignmentOmrPreviewItem(
        int number,
        @Schema(allowableValues = {"READ", "REVIEW"}) String state,
        @Schema(nullable = true) String value
) {
    public static AssignmentOmrPreviewItem from(ExamService.OmrPreviewItem item) {
        return new AssignmentOmrPreviewItem(item.number(), item.state(), item.value());
    }
}
