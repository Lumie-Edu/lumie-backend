package com.lumie.exam.domain.vo;

import com.lumie.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OmrTemplateMappingTest {
    @Test
    void explicitlySelectsEightPhoneColumnsAndPreservesNinthColumn() {
        OmrTemplateMapping mapping = OmrTemplateMapping.confirm(
                List.of(1, 2, 3, 4, 5, 6, 7, 8, 9), List.of(2, 3, 4, 5, 6, 7, 8, 9));
        assertThat(mapping.selectedPhoneColumns()).containsExactly(2, 3, 4, 5, 6, 7, 8, 9);
        assertThat(mapping.excludedPhoneColumns()).containsExactly(1);
    }

    @Test
    void retainsAllEightColumnsWhenThereAreOnlyEight() {
        OmrTemplateMapping mapping = OmrTemplateMapping.confirm(
                List.of(1, 2, 3, 4, 5, 6, 7, 8), List.of(1, 2, 3, 4, 5, 6, 7, 8));
        assertThat(mapping.excludedPhoneColumns()).isEmpty();
    }

    @Test
    void rejectsMissingDuplicateOrOutOfOrderPhoneMapping() {
        assertThatThrownBy(() -> OmrTemplateMapping.confirm(
                List.of(1, 2, 3, 4, 5, 6, 7, 8, 9), List.of(1, 2, 3, 4, 5, 6, 7)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> OmrTemplateMapping.confirm(
                List.of(1, 2, 3, 4, 5, 6, 7, 8, 9), List.of(1, 2, 3, 4, 5, 6, 7, 7)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> OmrTemplateMapping.confirm(
                List.of(1, 2, 3, 4, 5, 6, 7, 8, 9), List.of(9, 2, 3, 4, 5, 6, 7, 8)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsSelectingColumnsNotPresentInSource() {
        assertThatThrownBy(() -> OmrTemplateMapping.confirm(
                List.of(1, 2, 3, 4, 5, 6, 7, 8), List.of(1, 2, 3, 4, 5, 6, 7, 9)))
                .isInstanceOf(BusinessException.class);
    }
    @Test
    void directConstructionCannotBypassTheEightColumnInvariant() {
        assertThatThrownBy(() -> new OmrTemplateMapping(List.of(1, 2, 3), List.of()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new OmrTemplateMapping(
                List.of(1, 2, 3, 4, 5, 6, 7, 8), List.of(8)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void selectsEightColumnsFromALongerIdentificationGrid() {
        var columns = java.util.stream.IntStream.rangeClosed(1, 12).boxed().toList();
        var mapping = OmrTemplateMapping.confirm(columns, List.of(1, 2, 4, 5, 7, 8, 10, 12));
        assertThat(mapping.excludedPhoneColumns()).containsExactly(3, 6, 9, 11);
    }

    private static final List<Integer> EIGHT = List.of(1, 2, 3, 4, 5, 6, 7, 8);

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("invalidConfirmSelections")
    void rejectsEachInvalidSourceOrSelection(List<Integer> source, List<Integer> selected) {
        assertThatThrownBy(() -> OmrTemplateMapping.confirm(source, selected))
                .isInstanceOf(BusinessException.class);
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> invalidConfirmSelections() {
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of(null, EIGHT),
                org.junit.jupiter.params.provider.Arguments.of(EIGHT, null),
                org.junit.jupiter.params.provider.Arguments.of(List.of(1, 2, 3, 4, 5, 6, 7), EIGHT),
                org.junit.jupiter.params.provider.Arguments.of(java.util.Arrays.asList(null, 2, 3, 4, 5, 6, 7, 8), EIGHT),
                org.junit.jupiter.params.provider.Arguments.of(EIGHT, java.util.Arrays.asList(null, 2, 3, 4, 5, 6, 7, 8)),
                org.junit.jupiter.params.provider.Arguments.of(List.of(0, 2, 3, 4, 5, 6, 7, 8), EIGHT),
                org.junit.jupiter.params.provider.Arguments.of(List.of(1, 2, 3, 4, 5, 6, 7, 101), EIGHT),
                org.junit.jupiter.params.provider.Arguments.of(List.of(1, 1, 3, 4, 5, 6, 7, 8), EIGHT),
                org.junit.jupiter.params.provider.Arguments.of(List.of(2, 1, 3, 4, 5, 6, 7, 8), EIGHT)
        );
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("invalidDirectMappings")
    void rejectsInvalidDirectMapping(List<Integer> selected, List<Integer> excluded) {
        assertThatThrownBy(() -> new OmrTemplateMapping(selected, excluded))
                .isInstanceOf(BusinessException.class);
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> invalidDirectMappings() {
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of(null, List.of()),
                org.junit.jupiter.params.provider.Arguments.of(EIGHT, null),
                org.junit.jupiter.params.provider.Arguments.of(EIGHT, List.of(9, 9)),
                org.junit.jupiter.params.provider.Arguments.of(java.util.Arrays.asList(null, 2, 3, 4, 5, 6, 7, 8), List.of()),
                org.junit.jupiter.params.provider.Arguments.of(EIGHT, java.util.Collections.singletonList(null)),
                org.junit.jupiter.params.provider.Arguments.of(List.of(0, 2, 3, 4, 5, 6, 7, 8), List.of()),
                org.junit.jupiter.params.provider.Arguments.of(List.of(1, 2, 3, 4, 5, 6, 7, 101), List.of()),
                org.junit.jupiter.params.provider.Arguments.of(EIGHT, List.of(0)),
                org.junit.jupiter.params.provider.Arguments.of(EIGHT, List.of(101)),
                org.junit.jupiter.params.provider.Arguments.of(List.of(1, 1, 3, 4, 5, 6, 7, 8), List.of()),
                org.junit.jupiter.params.provider.Arguments.of(List.of(2, 1, 3, 4, 5, 6, 7, 8), List.of())
        );
    }

}
