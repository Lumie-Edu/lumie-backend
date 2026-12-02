package com.lumie.ai.domain.vo;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Explicit approval bound to a specific server-created staff termination preview. */
public record StaffTerminationConfirmationCommand(UUID previewId) {
    private static final String PREFIX = "/퇴사확인 ";

    public StaffTerminationConfirmationCommand {
        Objects.requireNonNull(previewId);
    }

    public String message() {
        return PREFIX + previewId;
    }

    public static Optional<StaffTerminationConfirmationCommand> parse(String message) {
        if (message == null || !message.strip().startsWith(PREFIX)) return Optional.empty();
        String value = message.strip().substring(PREFIX.length());
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equals(value) ? Optional.of(new StaffTerminationConfirmationCommand(id)) : Optional.empty();
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
