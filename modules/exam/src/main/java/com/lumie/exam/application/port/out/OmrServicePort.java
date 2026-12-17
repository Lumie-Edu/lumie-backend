package com.lumie.exam.application.port.out;

import com.lumie.exam.domain.vo.OmrTemplateCell;

import java.util.List;
import java.util.Map;

public interface OmrServicePort {

    OmrGradingResult gradeOmrImage(byte[] imageData,
                                    String tenantSlug,
                                    Map<String, String> correctAnswers,
                                    Map<String, Integer> questionScores,
                                    Map<String, String> questionTypes);

    OmrGradingResult gradeRegisteredOmrImage(byte[] imageData,
                                             String tenantSlug,
                                             Map<String, String> correctAnswers,
                                             Map<String, Integer> questionScores,
                                             Map<String, String> questionTypes,
                                             RegisteredForm form);

    record RegisteredLayout(int width, int height, List<OmrTemplateCell> cells,
                            List<Integer> phoneColumns, String digest) {}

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
