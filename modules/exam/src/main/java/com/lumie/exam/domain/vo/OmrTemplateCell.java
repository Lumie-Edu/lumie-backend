package com.lumie.exam.domain.vo;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;

import java.util.Set;

/** A proposed or manually corrected cell in the original image coordinate space. */
public record OmrTemplateCell(String kind, double x, double y, Integer question,
                              String value, Integer column, String place, Integer width, Integer height) {
    public OmrTemplateCell(String kind, double x, double y, Integer question,
                           String value, Integer column, String place) {
        this(kind, x, y, question, value, column, place, null, null);
    }

    public OmrTemplateCell at(double newX, double newY) {
        return new OmrTemplateCell(kind, newX, newY, question, value, column, place, width, height);
    }

    public OmrTemplateCell {
        if ((width == null) != (height == null) || (width != null && (width <= 0 || height <= 0))) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        boolean validCoordinates = Double.isFinite(x) && Double.isFinite(y) && x >= 0 && y >= 0;
        boolean digit = value != null && value.matches("[0-9]");
        boolean positiveQuestion = question != null && question >= 1 && question <= 500;
        boolean valid = switch (kind == null ? "" : kind) {
            case "OBJECTIVE" -> positiveQuestion && value != null && value.matches("([1-9]|1[0-9]|20)")
                    && column == null && place == null;
            case "PHONE" -> question == null && digit && column != null && column >= 1 && column <= 100
                    && place == null;
            case "NUMERIC" -> positiveQuestion && digit && column == null
                    && place != null && Set.of("hundreds", "tens", "ones").contains(place);
            default -> false;
        };
        if (!validCoordinates || !valid) throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
    }

    public String semanticKey() {
        return switch (kind) {
            case "OBJECTIVE" -> kind + ":" + question + ":" + value;
            case "PHONE" -> kind + ":" + column + ":" + value;
            case "NUMERIC" -> kind + ":" + question + ":" + place + ":" + value;
            default -> throw new IllegalStateException("Invalid OMR cell kind");
        };
    }
}
