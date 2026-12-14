package com.lumie.exam.application.event;

import com.lumie.event.DomainEvent;

/** Durable request for one tenant-bound blank-OMR analysis attempt. */
public record OmrTemplateAnalysisRequestedEvent(Long jobId, Long examId, String tenantSlug,
                                                String sourceDigest) implements DomainEvent {}
