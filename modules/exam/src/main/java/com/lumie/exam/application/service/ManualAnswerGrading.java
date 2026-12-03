package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.port.out.OmrServicePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.exception.ExamErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Scores a manual submission against the current answer key. */
final class ManualAnswerGrading {

    private ManualAnswerGrading() {
    }

    static OmrServicePort.OmrGradingResult grade(Exam exam, Map<String, String> answers) {
        if (answers == null) {
            throw new BusinessException(ExamErrorCode.INVALID_ANSWER_DATA, "Answers are required");
        }
        validateManualAnswerKeys(exam, answers);

        List<OmrServicePort.OmrQuestionResult> questions = java.util.stream.IntStream
                .rangeClosed(1, exam.getTotalQuestions())
                .mapToObj(questionNumber -> {
                    String key = String.valueOf(questionNumber);
                    String selected = normalizeManualAnswer(answers.get(key));
                    String correct = exam.getCorrectAnswerForQuestion(questionNumber);
                    int maxScore = exam.getScoreForQuestion(questionNumber);
                    int earnedScore = Objects.equals(selected, correct) ? maxScore : 0;
                    return new OmrServicePort.OmrQuestionResult(
                            questionNumber,
                            selected,
                            correct,
                            maxScore,
                            earnedScore,
                            exam.getQuestionType(questionNumber)
                    );
                })
                .toList();

        int totalScore = questions.stream()
                .mapToInt(OmrServicePort.OmrQuestionResult::earnedScore)
                .sum();
        return new OmrServicePort.OmrGradingResult(totalScore, 0, null, questions);
    }

    private static void validateManualAnswerKeys(Exam exam, Map<String, String> answers) {
        for (String key : answers.keySet()) {
            int questionNumber;
            try {
                questionNumber = Integer.parseInt(key);
            } catch (NumberFormatException e) {
                throw new BusinessException(ExamErrorCode.INVALID_ANSWER_DATA,
                        "Question number must be numeric: " + key);
            }

            if (questionNumber < 1 || questionNumber > exam.getTotalQuestions()) {
                throw new BusinessException(ExamErrorCode.INVALID_ANSWER_DATA,
                        "Question number out of range: " + questionNumber);
            }
        }
    }

    private static String normalizeManualAnswer(String selected) {
        if (selected == null) {
            return null;
        }
        String normalized = selected.trim();
        return normalized.isEmpty() ? null : normalized;
    }

}
