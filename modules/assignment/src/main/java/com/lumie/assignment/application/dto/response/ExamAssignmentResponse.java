package com.lumie.assignment.application.dto.response;

import com.lumie.exam.api.ExamService;
import java.util.List;
import io.swagger.v3.oas.annotations.media.Schema;

public record ExamAssignmentResponse(
    Long id,
    String name,
    String category,
    @Schema(nullable = true) String gradingType,
    @Schema(nullable = true)
    String gradeScale,
    int totalQuestions,
    int totalPossibleScore,
    @Schema(nullable = true) Integer passScore,
    List<ExamService.OmrQuestionInput> omrInput
) {
}
