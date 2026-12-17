package com.lumie.exam.domain.vo;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Original-image dimensions, valid cell proposals, and source phone columns. */
public record OmrTemplateDocument(int width, int height, List<OmrTemplateCell> cells,
                                  List<Integer> sourcePhoneColumns, Integer suggestedPhoneExcludedColumn,
                                  NameBox nameBox) {
    /** Normalized handwriting bounds, independent of the marking grid. */
    public record NameBox(double left, double top, double right, double bottom) {
        public NameBox {
            if (!(0 <= left && left < right && right <= 1 && 0 <= top && top < bottom && bottom <= 1)) {
                throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
            }
        }
    }

    public OmrTemplateDocument(int width, int height, List<OmrTemplateCell> cells,
                               List<Integer> columns, Integer suggestion) {
        this(width, height, cells, columns, suggestion, null);
    }

    public OmrTemplateDocument {
        if (width < 1 || height < 1 || width > 32768 || height > 32768
                || cells == null || cells.size() > 5000 || sourcePhoneColumns == null
                || sourcePhoneColumns.size() > 20 || cells.stream().anyMatch(Objects::isNull)
                || sourcePhoneColumns.stream().anyMatch(Objects::isNull)
                || new HashSet<>(sourcePhoneColumns).size() != sourcePhoneColumns.size()
                || (suggestedPhoneExcludedColumn != null && (sourcePhoneColumns.size() != 9
                    || !sourcePhoneColumns.contains(suggestedPhoneExcludedColumn)))) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        Set<String> semantics = new HashSet<>();
        Set<String> positions = new HashSet<>();
        for (OmrTemplateCell cell : cells) {
            if (cell.x() >= width || cell.y() >= height
                    || (cell.width() != null && (cell.width() > width || cell.height() > height))
                    || !semantics.add(cell.semanticKey())
                    || !positions.add(cell.x() + ":" + cell.y())
                    || ("PHONE".equals(cell.kind()) && !sourcePhoneColumns.contains(cell.column()))) {
                throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
            }
        }
        cells = List.copyOf(cells);
        sourcePhoneColumns = List.copyOf(sourcePhoneColumns);
    }

    public int questionCount() {
        return cells.stream().map(OmrTemplateCell::question).filter(Objects::nonNull)
                .mapToInt(Integer::intValue).max().orElse(0);
    }

    public void validateForConfirmation(List<Integer> selectedColumns, Integer totalQuestions) {
        OmrTemplateMapping.confirm(sourcePhoneColumns, selectedColumns);
        boolean hasAnswerCell = cells.stream().anyMatch(cell -> "OBJECTIVE".equals(cell.kind()) || "NUMERIC".equals(cell.kind()));
        boolean eachSelectedColumnHasCells = selectedColumns.stream().allMatch(column ->
                java.util.stream.IntStream.rangeClosed(0, 9).allMatch(digit ->
                        cells.stream().anyMatch(cell -> "PHONE".equals(cell.kind())
                                && column.equals(cell.column()) && Integer.toString(digit).equals(cell.value()))));
        if (!hasAnswerCell || !eachSelectedColumnHasCells || totalQuestions == null || totalQuestions < 1) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        for (int question = 1; question <= totalQuestions; question++) {
            final int currentQuestion = question;
            long choices = cells.stream().filter(cell -> "OBJECTIVE".equals(cell.kind())
                    && Integer.valueOf(currentQuestion).equals(cell.question())).count();
            long numbers = cells.stream().filter(cell -> "NUMERIC".equals(cell.kind())
                    && Integer.valueOf(currentQuestion).equals(cell.question())).count();
            if ((choices == 0 && numbers == 0) || (choices > 0 && numbers > 0)
                    || (choices > 0 && choices < 2)) {
                throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
            }
        }
    }
}
