package com.lumie.exam.application.dto.message;

import java.io.Serializable;

public record OmrTemplateAnalysisMessage(Long jobId, Long examId, String tenantSlug,
                                         String sourceDigest, int schemaVersion) implements Serializable {}
