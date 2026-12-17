package com.lumie.exam.domain.vo;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.vo.OmrTemplateDocument.CornerMark;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OmrTemplateDocumentTest {
    @Test
    void requiresFourOrderedCornersWithFinitePositionsAndPositiveDimensions() {
        var marks = new ArrayList<>(List.of(new CornerMark(5, 5, 4, 4),
                new CornerMark(95, 5, 4, 4), new CornerMark(95, 95, 4, 4),
                new CornerMark(5, 95, 4, 4)));
        for (var invalid : List.of(new CornerMark(-1, 5, 4, 4), new CornerMark(100, 5, 4, 4),
                new CornerMark(5, -1, 4, 4), new CornerMark(5, 100, 4, 4),
                new CornerMark(5, 5, 0, 4), new CornerMark(5, 5, 101, 4),
                new CornerMark(5, 5, 4, 0), new CornerMark(5, 5, 4, 101),
                new CornerMark(Double.NaN, 5, 4, 4), marks.get(1), marks.get(3))) {
            marks.set(0, invalid);
            assertThatThrownBy(() -> new OmrTemplateDocument(100, 100, List.of(), List.of(), null, null, marks))
                    .isInstanceOf(BusinessException.class);
        }
        marks.set(0, null);
        assertThatThrownBy(() -> new OmrTemplateDocument(100, 100, List.of(), List.of(), null, null, marks))
                .isInstanceOf(BusinessException.class);
        marks.remove(0);
        assertThatThrownBy(() -> new OmrTemplateDocument(100, 100, List.of(), List.of(), null, null, marks))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void confirmationRejectsPhoneColumnWithMissingDigits() {
        var cells = new java.util.ArrayList<OmrTemplateCell>();
        for (int column = 1; column <= 8; column++) {
            cells.add(new OmrTemplateCell("PHONE", column * 10, 20, null, "0", column, null));
        }
        cells.add(new OmrTemplateCell("OBJECTIVE", 20, 50, 1, "1", null, null));
        cells.add(new OmrTemplateCell("OBJECTIVE", 30, 50, 1, "2", null, null));
        var document = new OmrTemplateDocument(100, 100, cells, List.of(1,2,3,4,5,6,7,8), null);
        assertThatThrownBy(() -> document.validateForConfirmation(List.of(1,2,3,4,5,6,7,8), 1))
                .isInstanceOf(BusinessException.class);
    }
    @Test
    void rejectsOutOfBoundsAndNonfiniteCoordinates() {
        assertThatThrownBy(() -> new OmrTemplateDocument(100, 100,
                List.of(new OmrTemplateCell("OBJECTIVE", -1, 20, 1, "1", null, null)), List.of(), null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new OmrTemplateDocument(100, 100,
                List.of(new OmrTemplateCell("OBJECTIVE", Double.NaN, 20, 1, "1", null, null)), List.of(), null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsDuplicateCellMeaningOrPosition() {
        var first = new OmrTemplateCell("OBJECTIVE", 10, 20, 1, "1", null, null);
        var sameMeaning = new OmrTemplateCell("OBJECTIVE", 11, 21, 1, "1", null, null);
        var samePosition = new OmrTemplateCell("OBJECTIVE", 10, 20, 1, "2", null, null);
        assertThatThrownBy(() -> new OmrTemplateDocument(100, 100, List.of(first, sameMeaning), List.of(), null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new OmrTemplateDocument(100, 100, List.of(first, samePosition), List.of(), null))
                .isInstanceOf(BusinessException.class);
    }
    @Test
    void confirmationRejectsMissingExamQuestionsAfterPhoneValidationSucceeds() {
        var cells = completePhoneGrid();
        cells.add(new OmrTemplateCell("OBJECTIVE", 20, 50, 1, "1", null, null));
        cells.add(new OmrTemplateCell("OBJECTIVE", 30, 50, 1, "2", null, null));
        var document = new OmrTemplateDocument(100, 100, cells, PHONE_COLUMNS, null);
        document.validateForConfirmation(PHONE_COLUMNS, 1);
        assertThatThrownBy(() -> document.validateForConfirmation(PHONE_COLUMNS, 2))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> document.validateForConfirmation(PHONE_COLUMNS, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> document.validateForConfirmation(PHONE_COLUMNS, 0))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void checksEachImageBoundaryAndPhoneColumnReference() {
        assertThatThrownBy(() -> new OmrTemplateDocument(100, 100,
                List.of(new OmrTemplateCell("OBJECTIVE", 100, 3, 1, "1", null, null)), List.of(), null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new OmrTemplateDocument(100, 100,
                List.of(new OmrTemplateCell("OBJECTIVE", 3, 100, 1, "1", null, null)), List.of(), null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new OmrTemplateDocument(100, 100,
                List.of(new OmrTemplateCell("PHONE", 3, 4, null, "0", 9, null)), PHONE_COLUMNS, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsObjectiveAndNumericCellsForTheSameQuestion() {
        var cells = completePhoneGrid();
        cells.add(new OmrTemplateCell("NUMERIC", 20, 50, 1, "0", null, "ones"));
        new OmrTemplateDocument(100, 100, cells, PHONE_COLUMNS, null).validateForConfirmation(PHONE_COLUMNS, 1);
        cells.add(new OmrTemplateCell("OBJECTIVE", 30, 50, 1, "1", null, null));
        var mixed = new OmrTemplateDocument(100, 100, cells, PHONE_COLUMNS, null);
        assertThat(mixed.questionCount()).isEqualTo(1);
        assertThatThrownBy(() -> mixed.validateForConfirmation(PHONE_COLUMNS, 1))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsSingleChoiceQuestionAndMissingAnswers() {
        var cells = completePhoneGrid();
        var missing = new OmrTemplateDocument(100, 100, cells, PHONE_COLUMNS, null);
        assertThatThrownBy(() -> missing.validateForConfirmation(PHONE_COLUMNS, 1))
                .isInstanceOf(BusinessException.class);
        cells.add(new OmrTemplateCell("OBJECTIVE", 30, 50, 1, "1", null, null));
        var single = new OmrTemplateDocument(100, 100, cells, PHONE_COLUMNS, null);
        assertThatThrownBy(() -> single.validateForConfirmation(PHONE_COLUMNS, 1))
                .isInstanceOf(BusinessException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("invalidDocuments")
    void rejectsEachInvalidDocumentBoundary(int width, int height, List<OmrTemplateCell> cells,
                                             List<Integer> sourceColumns, Integer suggestion) {
        assertThatThrownBy(() -> new OmrTemplateDocument(width, height, cells, sourceColumns, suggestion))
                .isInstanceOf(BusinessException.class);
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> invalidDocuments() {
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of(0, 100, List.of(), List.of(), null),
                org.junit.jupiter.params.provider.Arguments.of(100, 0, List.of(), List.of(), null),
                org.junit.jupiter.params.provider.Arguments.of(32769, 100, List.of(), List.of(), null),
                org.junit.jupiter.params.provider.Arguments.of(100, 32769, List.of(), List.of(), null),
                org.junit.jupiter.params.provider.Arguments.of(100, 100, null, List.of(), null),
                org.junit.jupiter.params.provider.Arguments.of(100, 100, java.util.Collections.nCopies(5001, null), List.of(), null),
                org.junit.jupiter.params.provider.Arguments.of(100, 100, List.of(), null, null),
                org.junit.jupiter.params.provider.Arguments.of(100, 100, List.of(), java.util.stream.IntStream.rangeClosed(1, 101).boxed().toList(), null),
                org.junit.jupiter.params.provider.Arguments.of(100, 100, java.util.Collections.singletonList(null), List.of(), null),
                org.junit.jupiter.params.provider.Arguments.of(100, 100, List.of(), java.util.Collections.singletonList(null), null),
                org.junit.jupiter.params.provider.Arguments.of(100, 100, List.of(), List.of(1, 1), null),
                org.junit.jupiter.params.provider.Arguments.of(100, 100, List.of(), PHONE_COLUMNS, 1),
                org.junit.jupiter.params.provider.Arguments.of(100, 100, List.of(), List.of(1, 2, 3, 4, 5, 6, 7, 8, 9), 10)
        );
    }

    private static final List<Integer> PHONE_COLUMNS = List.of(1, 2, 3, 4, 5, 6, 7, 8);

    private List<OmrTemplateCell> completePhoneGrid() {
        var cells = new ArrayList<OmrTemplateCell>();
        for (int column : PHONE_COLUMNS) {
            for (int digit = 0; digit < 10; digit++) {
                cells.add(new OmrTemplateCell("PHONE", column * 10, 20 + digit, null, Integer.toString(digit), column, null));
            }
        }
        return cells;
    }

    @Test
    void validatesThePrintedOptionsAndOnlyTheDigitsNeededForTheAnswer() {
        var cells = completePhoneGrid();
        for (int choice = 1; choice <= 4; choice++) {
            cells.add(new OmrTemplateCell("OBJECTIVE", choice * 10, 45, 1, String.valueOf(choice), null, null));
        }
        cells.add(new OmrTemplateCell("NUMERIC", 20, 50, 2, "1", null, "hundreds"));
        cells.add(new OmrTemplateCell("NUMERIC", 40, 50, 2, "5", null, "ones"));
        var gap = new OmrTemplateDocument(100, 100, cells, PHONE_COLUMNS, null);
        assertThatThrownBy(() -> gap.validateForConfirmation(PHONE_COLUMNS, 2)).isInstanceOf(BusinessException.class);
        cells.add(new OmrTemplateCell("NUMERIC", 30, 50, 2, "0", null, "tens"));
        var form = new OmrTemplateDocument(100, 100, cells, PHONE_COLUMNS, null);
        form.validateForConfirmation(PHONE_COLUMNS, 2);
        form.validateAnswerKey(1, Map.of("1", "4"));
        form.validateAnswerKey(2, Map.of("1", "4", "2", "105"));
        form.validateAnswerKey(2, Map.of("1", "1", "2", "5"));
        for (String invalid : List.of("15", "100", "1050", "05", "-1", "abc")) {
            assertThatThrownBy(() -> form.validateAnswerKey(2, Map.of("1", "1", "2", invalid)))
                    .isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> form.validateAnswerKey(1, Map.of("1", "5"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> form.validateAnswerKey(2, Map.of("1", "1"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> form.validateAnswerKey(1, Map.of("2", "4"))).isInstanceOf(BusinessException.class);
    }
}
