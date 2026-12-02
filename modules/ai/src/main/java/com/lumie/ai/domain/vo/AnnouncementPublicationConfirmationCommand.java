package com.lumie.ai.domain.vo;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Explicit approval bound to a specific server-created class cancellation notice preview. */
public record AnnouncementPublicationConfirmationCommand(UUID previewId) {
    private static final String PREFIX = "/공지게시확인 ";

    public AnnouncementPublicationConfirmationCommand {
        Objects.requireNonNull(previewId);
    }

    public String message() {
        return PREFIX + previewId;
    }

    public static Optional<AnnouncementPublicationConfirmationCommand> parse(String message) {
        if (message == null || !message.strip().startsWith(PREFIX)) return Optional.empty();
        String value = message.strip().substring(PREFIX.length());
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equals(value) ? Optional.of(new AnnouncementPublicationConfirmationCommand(id)) : Optional.empty();
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
