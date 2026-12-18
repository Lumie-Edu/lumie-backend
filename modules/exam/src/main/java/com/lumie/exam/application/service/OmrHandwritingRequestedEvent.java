package com.lumie.exam.application.service;

public record OmrHandwritingRequestedEvent(String tenantSlug, Long tenantId, Long examId,
                                            Long submissionId, Long jobId, int imageIndex) {}
