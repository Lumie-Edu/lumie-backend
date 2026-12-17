package com.lumie.exam.application.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrTemplateCell;
import com.lumie.exam.domain.vo.OmrTemplateDocument;

import java.util.List;
import java.util.Locale;

/** Worker result; all geometry is validated again in the backend. */
public record OmrTemplateAnalysisCallback(Long jobId, Long examId, String tenantSlug,
                                          String sourceDigest, int schemaVersion,
                                          Boolean success, WorkerDraft draft, String errorCode) {
    public record WorkerDraft(int width, int height, Boolean confirmed,
                              @JsonProperty("excluded_phone_column") Integer excludedPhoneColumn,
                              @JsonProperty("suggested_phone_excluded_column") Integer suggestedPhoneExcludedColumn,
                              List<WorkerCell> cells,
                              @JsonProperty("name_box") List<Double> nameBox,
                              @JsonProperty("corner_marks") List<OmrTemplateDocument.CornerMark> cornerMarks) {
        public OmrTemplateDocument toDocument() {
            if (!Boolean.FALSE.equals(confirmed) || excludedPhoneColumn != null || cells == null) {
                throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
            }
            var converted = cells.stream().map(WorkerCell::toCell).toList();
            var columns = converted.stream().filter(c -> "PHONE".equals(c.kind()))
                    .map(OmrTemplateCell::column).distinct().sorted().toList();
            if (nameBox != null && (nameBox.size() != 4 || nameBox.stream().anyMatch(java.util.Objects::isNull))) {
                throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
            }
            var box = nameBox == null ? null : new OmrTemplateDocument.NameBox(
                    nameBox.get(0), nameBox.get(1), nameBox.get(2), nameBox.get(3));
            return new OmrTemplateDocument(width, height, converted, columns, suggestedPhoneExcludedColumn, box, cornerMarks);
        }
    }

    public record WorkerCell(String kind, double x, double y, String value, Integer question,
                             Integer column, String place, Integer width, Integer height) {
        public OmrTemplateCell toCell() {
            if (kind == null) throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
            return new OmrTemplateCell(kind.toUpperCase(Locale.ROOT), x, y, question, value, column, place, width, height);
        }
    }
}
