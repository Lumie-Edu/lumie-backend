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
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "academy_assistant_turns", uniqueConstraints = @UniqueConstraint(
        name = "uq_academy_assistant_turn_request",
        columnNames = {"tenant_id", "conversation_id", "idempotency_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AcademyAssistantTurn extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Generated(event = EventType.INSERT)
    @Column(name = "user_message_id", nullable = false, insertable = false, updatable = false)
    private Long userMessageId;

    @Generated(event = EventType.INSERT)
    @Column(name = "assistant_message_id", nullable = false, insertable = false, updatable = false)
    private Long assistantMessageId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false,
            foreignKey = @ForeignKey(name = "fk_academy_assistant_turn_conversation"))
    private AcademyAssistantConversation conversation;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private Long ownerId;

    @Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64, updatable = false)
    private String requestFingerprint;

    @Column(name = "request_text", nullable = false, length = 2000, updatable = false)
    private String requestText;

    @Column(name = "selection_handle", length = 128, updatable = false)
    private String selectionHandle;

    @Column(name = "status", nullable = false, length = 24)
    private String status;

    @Column(name = "generation", nullable = false)
    private int generation;

    @Column(name = "attempt_token", length = 64)
    private String attemptToken;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Column(name = "deadline_at", nullable = false)
    private Instant deadlineAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "retry_key", length = 128)
    private String retryKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evidence_json", columnDefinition = "jsonb")
    private JsonNode evidenceJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_json", columnDefinition = "jsonb")
    private JsonNode responseJson;

    public AcademyAssistantTurn(AcademyAssistantConversation conversation, Long ownerId,
                                String idempotencyKey, String requestFingerprint,
                                String requestText, String selectionHandle, Instant deadlineAt) {
        this.conversation = conversation;
        this.ownerId = ownerId;
        this.idempotencyKey = idempotencyKey;
        this.requestFingerprint = requestFingerprint;
        this.requestText = requestText;
        this.selectionHandle = selectionHandle;
        this.deadlineAt = deadlineAt;
        this.status = "PENDING";
        this.generation = 1;
    }

    public String claim(Instant now, Instant leaseExpiry) {
        if ("COMPLETED".equals(status) || "FAILED".equals(status)) {
            return null;
        }
        if ("PROCESSING".equals(status) && leaseUntil != null && leaseUntil.isAfter(now)) {
            return null;
        }
        status = "PROCESSING";
        attemptToken = UUID.randomUUID().toString();
        leaseUntil = leaseExpiry;
        return attemptToken;
    }

    public boolean ownsAttempt(int requestedGeneration, String requestedToken, Instant now) {
        return status.equals("PROCESSING") && generation == requestedGeneration
                && attemptToken != null && attemptToken.equals(requestedToken)
                && leaseUntil != null && leaseUntil.isAfter(now) && deadlineAt.isAfter(now);
    }

    public boolean isPastDeadline(Instant now) {
        return !deadlineAt.isAfter(now);
    }

    public void replaceEvidence(JsonNode evidenceJson) {
        this.evidenceJson = evidenceJson;
    }

    public void clearEvidence() {
        this.evidenceJson = null;
    }

    public void complete(JsonNode responseJson, Instant finishedAt) {
        this.responseJson = responseJson;
        this.status = "COMPLETED";
        this.finishedAt = finishedAt;
        this.leaseUntil = null;
    }

    public void scheduleRetry(Instant deadlineAt) {
        generation++;
        status = "PENDING";
        attemptToken = null;
        leaseUntil = null;
        this.deadlineAt = deadlineAt;
    }

    public void failPermanently(Instant finishedAt) {
        status = "FAILED";
        leaseUntil = null;
        this.finishedAt = finishedAt;
    }

    public void explicitRetry(String retryKey, Instant deadlineAt) {
        this.retryKey = retryKey;
        this.generation++;
        this.status = "PENDING";
        this.attemptToken = null;
        this.leaseUntil = null;
        this.deadlineAt = deadlineAt;
        this.evidenceJson = null;
        this.responseJson = null;
        this.finishedAt = null;
    }
}
