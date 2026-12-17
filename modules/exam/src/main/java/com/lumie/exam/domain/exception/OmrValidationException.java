package com.lumie.exam.domain.exception;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.ExtensionProperties;
import com.lumie.exam.domain.vo.OmrIssue;

import java.util.List;
import java.util.Map;

public class OmrValidationException extends BusinessException implements ExtensionProperties {
    private final List<OmrIssue> issues;

    public OmrValidationException(List<OmrIssue> issues) {
        super(ExamErrorCode.OMR_VALIDATION_FAILED);
        this.issues = List.copyOf(issues);
    }

    @Override
    public Map<String, Object> extensionProperties() {
        return Map.of("issues", issues);
    }
}
