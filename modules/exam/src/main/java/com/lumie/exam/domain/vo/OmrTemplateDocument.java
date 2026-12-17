package com.lumie.exam.domain.vo;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.Objects;
import java.util.Set;

/** Original-image dimensions, valid cell proposals, and source phone columns. */
public record OmrTemplateDocument(int width, int height, List<OmrTemplateCell> cells,
                                  List<Integer> sourcePhoneColumns, Integer suggestedPhoneExcludedColumn,
                                  NameBox nameBox, List<CornerMark> cornerMarks) {
    /** Source pixel centers in clockwise order from top left. */
    public record CornerMark(double x, double y, double width, double height) {}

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
        this(width, height, cells, columns, suggestion, null, null);
    }

    public OmrTemplateDocument {
        if (width < 1 || height < 1 || width > 32768 || height > 32768
                || cells == null || cells.size() > 5000 || sourcePhoneColumns == null
                || sourcePhoneColumns.size() > 100 || cells.stream().anyMatch(Objects::isNull)
                || sourcePhoneColumns.stream().anyMatch(Objects::isNull)
                || new HashSet<>(sourcePhoneColumns).size() != sourcePhoneColumns.size()
                || (suggestedPhoneExcludedColumn != null && (sourcePhoneColumns.size() != 9
                    || !sourcePhoneColumns.contains(suggestedPhoneExcludedColumn)))) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        // An unmarked draft receives its corners when the printable sheet is rendered.
        if (cornerMarks != null) {
            if (cornerMarks.size() != 4) throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
            for (int i = 0; i < 4; i++) {
                var mark = cornerMarks.get(i);
                if (mark == null || !(mark.x() >= 0 && mark.x() < width && mark.y() >= 0 && mark.y() < height
                        && mark.width() > 0 && mark.width() <= width && mark.height() > 0 && mark.height() <= height)
                        || (mark.x() > width / 2.0) != (i == 1 || i == 2)
                        || (mark.y() > height / 2.0) != (i >= 2)) {
                    throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
                }
            }
            cornerMarks = List.copyOf(cornerMarks);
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

    public List<CornerMark> requireCornerMarks() {
        if (cornerMarks == null) throw new BusinessException(ExamErrorCode.OMR_REGISTRATION_REQUIRED);
        return cornerMarks;
    }

    public int questionCount() {
        return cells.stream().map(OmrTemplateCell::question).filter(Objects::nonNull)
                .mapToInt(Integer::intValue).max().orElse(0);
    }

    private static final List<String> PLACES = List.of("ones", "tens", "hundreds");

    public void validateAnswerKey(int count, Map<String, String> answers) {
        if (answers == null || answers.size() != count || count < 1 || count > questionCount()) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        var byQuestion = cells.stream().filter(c -> c.question() != null)
                .collect(Collectors.groupingBy(OmrTemplateCell::question));
        for (int i = 1; i <= count; i++) {
            var group = byQuestion.get(i);
            var answer = answers.get(String.valueOf(i));
            if (group == null || answer == null || !canMark(group, answer)) {
                throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA,
                        i + "번 정답을 선택한 OMR 양식에 표시할 수 없습니다.");
            }
        }
    }

    private static boolean canMark(List<OmrTemplateCell> group, String answer) {
        if ("OBJECTIVE".equals(group.getFirst().kind())) {
            return group.stream().anyMatch(cell -> cell.value().equals(answer));
        }
        if (!answer.matches("0|[1-9][0-9]{0,2}")) return false;
        for (int i = 0; i < answer.length(); i++) {
            String place = PLACES.get(i);
            String digit = String.valueOf(answer.charAt(answer.length() - 1 - i));
            if (group.stream().noneMatch(c -> place.equals(c.place()) && digit.equals(c.value()))) {
                return false;
            }
        }
        return true;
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
            var places = cells.stream().filter(cell -> "NUMERIC".equals(cell.kind())
                    && Integer.valueOf(currentQuestion).equals(cell.question()))
                    .map(OmrTemplateCell::place).collect(Collectors.toSet());
            if (places.isEmpty() ? choices < 2
                    : choices != 0 || !places.containsAll(PLACES.subList(0, places.size()))) {
                throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
            }
        }
    }
}
