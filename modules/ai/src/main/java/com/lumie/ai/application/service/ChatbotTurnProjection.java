package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lumie.ai.application.service.ChatbotTurnService.TurnResponse;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;

/** Builds turn responses from stored data and the caller's already checked visibility. */
final class ChatbotTurnProjection {

    private ChatbotTurnProjection() {
    }

    static TurnResponse restrictedTurnResponse(ChatbotTurn turn) {
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(),
                turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false,
                JsonNodeFactory.instance.objectNode().put("templateCode", "limited")
                        .put("text", "현재 권한으로 이 답변을 조회할 수 없습니다."));
    }

    static boolean isSemanticAnswer(ChatbotTurn turn) {
        return turn.getResponseJson() != null && turn.getResponseJson().path("semanticVersion").asInt() == 2;
    }

    static TurnResponse semanticResponse(ChatbotTurn turn, boolean visible) {
        if (!visible) return restrictedTurnResponse(turn);
        return new TurnResponse(turn.getId(), turn.getUserMessageId(), turn.getAssistantMessageId(),
                turn.getRequestText(), turn.getCreatedAt(), turn.getStatus(), turn.getGeneration(), false,
                response(turn.getResponseJson()));
    }

    static JsonNode response(JsonNode json) {
        if (json == null || json.isNull() || json.isMissingNode()) return null;
        if (!json.isObject()) throw new AiException(AiErrorCode.INVALID_TOOL);
        return json;
    }

}
