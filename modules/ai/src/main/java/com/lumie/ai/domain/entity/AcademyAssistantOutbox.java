package com.lumie.ai.domain.entity;

import com.lumie.common.domain.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import com.fasterxml.jackson.databind.JsonNode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "academy_assistant_outbox", uniqueConstraints = @UniqueConstraint(
        name = "uq_academy_assistant_outbox_generation", columnNames = {"turn_id", "generation"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AcademyAssistantOutbox extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "turn_id", nullable = false,
            foreignKey = @ForeignKey(name = "fk_academy_assistant_outbox_turn"))
    private AcademyAssistantTurn turn;

    @Column(name = "generation", nullable = false)
    private int generation;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private JsonNode payload;

    @Column(name = "available_at", nullable = false)
    private Instant availableAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    public AcademyAssistantOutbox(AcademyAssistantTurn turn, int generation, JsonNode payload) {
        this(turn, generation, UUID.randomUUID(), payload);
    }

    public AcademyAssistantOutbox(AcademyAssistantTurn turn, int generation, UUID eventId, JsonNode payload) {
        this.turn = turn;
        this.generation = generation;
        this.eventId = eventId;
        this.payload = payload;
        this.availableAt = Instant.now();
    }

    public void markPublished(Instant publishedAt) {
        this.publishedAt = publishedAt;
    }
}
