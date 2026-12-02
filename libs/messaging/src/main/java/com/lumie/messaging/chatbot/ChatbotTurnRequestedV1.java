package com.lumie.messaging.chatbot;

/** Queue pointer for one durable chatbot turn attempt. No transcript or domain data is carried. */
public record ChatbotTurnRequestedV1(
        int version,
        String eventId,
        String tenantSlug,
        String turnId,
        int generation,
        String traceId
) {
}
