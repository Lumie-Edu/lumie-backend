package com.lumie.ai.domain.vo;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;

public record WeeklyAssistantReminder(int dayOfWeek, int hour, int minute, String text) {
    public static final String ZONE_ID = "Asia/Seoul";
    private static final ZoneId ZONE = ZoneId.of(ZONE_ID);

    public WeeklyAssistantReminder {
        if (dayOfWeek < 1 || dayOfWeek > 7 || hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            throw new IllegalArgumentException("Invalid weekly reminder time");
        }
        if (text == null || text.isBlank() || text.length() > 500
                || text.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid weekly reminder text");
        }
        text = text.strip();
    }

    public Instant nextAfter(Instant instant) {
        var date = instant.atZone(ZONE).toLocalDate()
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.of(dayOfWeek)));
        var occurrence = ZonedDateTime.of(date, LocalTime.of(hour, minute), ZONE);
        return occurrence.toInstant().isAfter(instant) ? occurrence.toInstant() : occurrence.plusWeeks(1).toInstant();
    }
}
