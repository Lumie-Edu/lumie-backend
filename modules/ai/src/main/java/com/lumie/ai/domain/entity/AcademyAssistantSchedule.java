package com.lumie.ai.domain.entity;

import com.lumie.ai.domain.vo.WeeklyAssistantReminder;
import com.lumie.common.domain.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "academy_assistant_schedules")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AcademyAssistantSchedule extends TenantScopedEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, updatable = false)
    private Long conversationId;
    @Column(nullable = false, updatable = false)
    private Long ownerId;
    @Column(nullable = false, length = 128, updatable = false)
    private String requestKey;
    @Column(nullable = false, updatable = false)
    private short dayOfWeek;
    @Column(nullable = false, updatable = false)
    private short minuteOfDay;
    @Column(nullable = false, length = 500, updatable = false)
    private String reminderText;
    @Column(nullable = false)
    private Instant nextRunAt;
    private Instant lastDeliveredAt;
    private Instant cancelledAt;
    @Version
    private long version;

    public AcademyAssistantSchedule(Long conversationId, Long ownerId, String requestKey,
                                    WeeklyAssistantReminder reminder, Instant nextRunAt) {
        this.conversationId = conversationId;
        this.ownerId = ownerId;
        this.requestKey = requestKey;
        this.dayOfWeek = (short) reminder.dayOfWeek();
        this.minuteOfDay = (short) (reminder.hour() * 60 + reminder.minute());
        this.reminderText = reminder.text();
        this.nextRunAt = nextRunAt;
    }

    public WeeklyAssistantReminder reminder() {
        return new WeeklyAssistantReminder(dayOfWeek, minuteOfDay / 60, minuteOfDay % 60, reminderText);
    }

    public boolean isDue(Instant now) {
        return cancelledAt == null && !nextRunAt.isAfter(now);
    }

    public void markDelivered(Instant now) {
        if (!isDue(now)) throw new IllegalStateException("Reminder is not due");
        lastDeliveredAt = now;
        // After downtime, deliver one reminder and resume the weekly cadence.
        nextRunAt = reminder().nextAfter(now);
    }

    public void cancel(Instant now) {
        if (cancelledAt == null) cancelledAt = now;
    }
}
