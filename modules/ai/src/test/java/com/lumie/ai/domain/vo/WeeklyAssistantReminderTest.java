package com.lumie.ai.domain.vo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class WeeklyAssistantReminderTest {

    @Test
    void usesKoreanLocalWeekdayAndTimeAndSkipsTheAlreadyDueSlot() {
        var monday = new WeeklyAssistantReminder(1, 9, 30, "다음 주 일정을 확인해요");
        assertThat(monday.nextAfter(Instant.parse("2026-11-29T23:59:59Z")))
                .isEqualTo(Instant.parse("2026-11-30T00:30:00Z"));
        assertThat(monday.nextAfter(Instant.parse("2026-11-30T00:30:00Z")))
                .isEqualTo(Instant.parse("2026-12-07T00:30:00Z"));
        assertThat(monday.nextAfter(Instant.parse("2026-12-22T00:29:59Z")))
                .isEqualTo(Instant.parse("2026-12-28T00:30:00Z"));
    }

    @Test
    void validatesDayTimeAndLiteralReminderText() {
        assertThat(new WeeklyAssistantReminder(7, 23, 59, " 메모 ").text()).isEqualTo("메모");
        assertThatThrownBy(() -> new WeeklyAssistantReminder(0, 0, 0, "메모")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WeeklyAssistantReminder(1, 24, 0, "메모")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WeeklyAssistantReminder(1, 0, 60, "메모")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WeeklyAssistantReminder(1, 0, 0, " ".repeat(12))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WeeklyAssistantReminder(1, 0, 0, "a".repeat(501))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WeeklyAssistantReminder(1, 0, 0, "a\u0000b")).isInstanceOf(IllegalArgumentException.class);
    }
}
