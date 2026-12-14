package com.lumie.exam.domain.vo;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** The eight source columns that represent the digits following the 010 prefix. */
public record OmrTemplateMapping(List<Integer> selectedPhoneColumns, List<Integer> excludedPhoneColumns) {

    public OmrTemplateMapping {
        if (selectedPhoneColumns == null || excludedPhoneColumns == null
                || selectedPhoneColumns.size() != 8 || excludedPhoneColumns.size() > 1
                || selectedPhoneColumns.stream().anyMatch(Objects::isNull)
                || excludedPhoneColumns.stream().anyMatch(Objects::isNull)
                || selectedPhoneColumns.stream().anyMatch(column -> column < 1 || column > 100)
                || excludedPhoneColumns.stream().anyMatch(column -> column < 1 || column > 100)
                || Set.copyOf(selectedPhoneColumns).size() != 8
                || !strictlyIncreasing(selectedPhoneColumns)
                || excludedPhoneColumns.stream().anyMatch(selectedPhoneColumns::contains)) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        selectedPhoneColumns = List.copyOf(selectedPhoneColumns);
        excludedPhoneColumns = List.copyOf(excludedPhoneColumns);
    }

    public static OmrTemplateMapping confirm(List<Integer> sourceColumns, List<Integer> selectedColumns) {
        if (sourceColumns == null || selectedColumns == null
                || (sourceColumns.size() != 8 && sourceColumns.size() != 9)
                || selectedColumns.size() != 8
                || sourceColumns.stream().anyMatch(Objects::isNull)
                || selectedColumns.stream().anyMatch(Objects::isNull)
                || sourceColumns.stream().anyMatch(column -> column < 1 || column > 100)
                || Set.copyOf(sourceColumns).size() != sourceColumns.size()
                || Set.copyOf(selectedColumns).size() != selectedColumns.size()
                || !strictlyIncreasing(sourceColumns)
                || !strictlyIncreasing(selectedColumns)
                || !sourceColumns.containsAll(selectedColumns)) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        List<Integer> excluded = sourceColumns.stream()
                .filter(column -> !selectedColumns.contains(column)).toList();
        return new OmrTemplateMapping(selectedColumns, excluded);
    }

    private static boolean strictlyIncreasing(List<Integer> values) {
        for (int i = 1; i < values.size(); i++) {
            if (values.get(i - 1) >= values.get(i)) return false;
        }
        return true;
    }
}
