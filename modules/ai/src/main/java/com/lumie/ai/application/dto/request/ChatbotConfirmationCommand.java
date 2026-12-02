package com.lumie.ai.application.dto.request;

import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

public record ChatbotConfirmationCommand(Action action, UUID previewId) {

    public enum Action {
        SCHEDULE("/예약확인"),
        TERMINATE_STAFF("/퇴사확인"),
        ENROLL_STUDENT("/수강등록확인"),
        PUBLISH_ANNOUNCEMENT("/공지게시확인"),
        GENERATE_REPORT("/성적표생성확인");

        private final String prefix;

        Action(String prefix) {
            this.prefix = prefix;
        }

        public String message(UUID previewId) {
            return prefix + " " + previewId;
        }
    }

    public static Optional<ChatbotConfirmationCommand> parse(String rawMessage) {
        if (rawMessage == null) return Optional.empty();
        String[] parts = rawMessage.strip().split("\\s+", 2);
        return Arrays.stream(Action.values()).filter(action -> action.prefix.equals(parts[0])).findFirst()
                .map(action -> new ChatbotConfirmationCommand(action, parsePreviewId(parts)));
    }

    private static UUID parsePreviewId(String[] parts) {
        if (parts.length == 2) {
            try {
                UUID id = UUID.fromString(parts[1]);
                if (id.toString().equals(parts[1])) return id;
            } catch (IllegalArgumentException ignored) {
                // Only a canonical server-generated identifier is accepted.
            }
        }
        throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID);
    }
}
