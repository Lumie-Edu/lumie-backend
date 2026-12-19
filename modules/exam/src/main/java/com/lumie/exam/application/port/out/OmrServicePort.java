package com.lumie.exam.application.port.out;

import com.lumie.exam.domain.vo.OmrTemplateCell;
import com.lumie.exam.domain.vo.OmrIssue;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import com.lumie.exam.domain.vo.OmrTemplateDocument.CornerMark;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

public interface OmrServicePort {

    List<OmrIssue> validateForm(byte[] reference, String tenantSlug, String digest,
                                OmrTemplateDocument document, List<Integer> phoneColumns);

    OmrGradingResult gradeRegisteredOmrImage(byte[] imageData,
                                             String tenantSlug,
                                             Map<String, String> correctAnswers,
                                             Map<String, Integer> questionScores,
                                             Map<String, String> questionTypes,
                                             RegisteredForm form);

    Map<String, String> previewAssignment(byte[] image, String tenantSlug, int count, RegisteredForm form);

    HandwritingReading readHandwriting(byte[] imageData, String tenantSlug, HandwritingForm form);

    record HandwritingReading(String name, String phone) {}

    record HandwritingForm(RegisteredForm form, OmrTemplateDocument.NameBox nameBox) {}

    record RegisteredLayout(int width, int height, List<OmrTemplateCell> cells,
                            List<Integer> phoneColumns, String digest,
                            @ArraySchema(schema = @Schema(implementation = CornerMark.class),
                                    minItems = 4, maxItems = 4) List<CornerMark> cornerMarks) {}

    record RegisteredForm(RegisteredLayout layout, byte[] reference) {}

    record OmrGradingResult(
            int totalScore,
            Integer grade,
            String phoneNumber,
            List<OmrQuestionResult> results
    ) {
    }

    record OmrQuestionResult(
            int questionNumber,
            String studentAnswer,
            String correctAnswer,
            int score,
            int earnedScore,
            String questionType
    ) {
    }
}
