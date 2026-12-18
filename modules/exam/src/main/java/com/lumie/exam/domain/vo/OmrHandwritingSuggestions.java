package com.lumie.exam.domain.vo;

import java.util.List;

public record OmrHandwritingSuggestions(Status status, List<Match> matches) {
    public enum Status { NOT_REQUESTED, PENDING, READY, UNAVAILABLE }

    public record Match(Long studentId, boolean nameMatched, boolean phoneMatched) {}

    public OmrHandwritingSuggestions {
        matches = List.copyOf(matches);
    }

    public static OmrHandwritingSuggestions pending() {
        return new OmrHandwritingSuggestions(Status.PENDING, List.of());
    }
}
