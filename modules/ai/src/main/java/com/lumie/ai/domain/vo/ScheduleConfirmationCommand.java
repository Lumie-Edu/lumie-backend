package com.lumie.ai.domain.vo;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Explicit, authenticated chat action. Natural-language approval is not a command. */
public record ScheduleConfirmationCommand(UUID previewId) {
    private static final String PREFIX = "/예약확인 ";

    public ScheduleConfirmationCommand {
        Objects.requireNonNull(previewId);
    }

    public String message() {
        return PREFIX + previewId;
    }

    public static Optional<ScheduleConfirmationCommand> parse(String message) {
        if (message == null || !message.strip().startsWith(PREFIX)) return Optional.empty();
        String value = message.strip().substring(PREFIX.length());
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equals(value) ? Optional.of(new ScheduleConfirmationCommand(id)) : Optional.empty();
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
