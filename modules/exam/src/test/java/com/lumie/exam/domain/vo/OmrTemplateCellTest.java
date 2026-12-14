package com.lumie.exam.domain.vo;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OmrTemplateCellTest {
    @ParameterizedTest
    @MethodSource("invalidCells")
    void rejectsEachInvalidCoordinateOrSemanticClass(String kind, double x, double y, Integer question,
                                                       String value, Integer column, String place) {
        assertThatThrownBy(() -> new OmrTemplateCell(kind, x, y, question, value, column, place))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));
    }

    static Stream<Arguments> invalidCells() {
        return Stream.of(
                Arguments.of(null, 2, 4, 1, "1", null, null),
                Arguments.of("CONTROL", 2, 4, 1, "1", null, null),
                Arguments.of("OBJECTIVE", Double.NaN, 4, 1, "1", null, null),
                Arguments.of("OBJECTIVE", 2, Double.POSITIVE_INFINITY, 1, "1", null, null),
                Arguments.of("OBJECTIVE", -2, 4, 1, "1", null, null),
                Arguments.of("OBJECTIVE", 2, -4, 1, "1", null, null),
                Arguments.of("OBJECTIVE", 2, 4, 0, "1", null, null),
                Arguments.of("OBJECTIVE", 2, 4, 501, "1", null, null),
                Arguments.of("OBJECTIVE", 2, 4, 1, null, null, null),
                Arguments.of("OBJECTIVE", 2, 4, 1, "21", null, null),
                Arguments.of("OBJECTIVE", 2, 4, 1, "1", 1, null),
                Arguments.of("OBJECTIVE", 2, 4, 1, "1", null, "ones"),
                Arguments.of("PHONE", 2, 4, 1, "0", 1, null),
                Arguments.of("PHONE", 2, 4, null, "10", 1, null),
                Arguments.of("PHONE", 2, 4, null, "0", null, null),
                Arguments.of("PHONE", 2, 4, null, "0", 0, null),
                Arguments.of("PHONE", 2, 4, null, "0", 101, null),
                Arguments.of("PHONE", 2, 4, null, "0", 1, "ones"),
                Arguments.of("NUMERIC", 2, 4, null, "0", null, "ones"),
                Arguments.of("NUMERIC", 2, 4, 1, "-1", null, "ones"),
                Arguments.of("NUMERIC", 2, 4, 1, "0", 1, "ones"),
                Arguments.of("NUMERIC", 2, 4, 1, "0", null, null),
                Arguments.of("NUMERIC", 2, 4, 1, "0", null, "units")
        );
    }

    @Test
    void includesThePlaceInTheIdentityOfNumericCells() {
        var tens = new OmrTemplateCell("NUMERIC", 2, 4, 500, "0", null, "tens");
        var ones = new OmrTemplateCell("NUMERIC", 2, 5, 500, "0", null, "ones");
        assertThat(tens.semanticKey()).isEqualTo("NUMERIC:500:tens:0");
        assertThat(ones.semanticKey()).isEqualTo("NUMERIC:500:ones:0");
    }
}
