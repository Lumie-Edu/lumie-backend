package com.lumie.messaging.academyassistant;

/** Queue pointer for one durable academy assistant turn attempt. No transcript or domain data is carried. */
public record AcademyAssistantTurnRequestedV1(
        int version,
        String eventId,
        String tenantSlug,
        String turnId,
        int generation,
        String traceId
) {
}
