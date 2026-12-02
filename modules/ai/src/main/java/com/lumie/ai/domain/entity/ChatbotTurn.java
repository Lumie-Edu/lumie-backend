package com.lumie.ai.domain.entity;

import com.lumie.common.domain.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
@Table(name = "chatbot_turns", uniqueConstraints = @UniqueConstraint(
        name = "uq_chatbot_turn_request",
        columnNames = {"tenant_id", "conversation_id", "idempotency_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatbotTurn extends TenantScopedEntity {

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
            foreignKey = @ForeignKey(name = "fk_chatbot_turn_conversation"))
    private ChatbotConversation conversation;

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

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "selection_receipt_json", columnDefinition = "jsonb")
    @Getter(AccessLevel.NONE)
    private JsonNode selectionReceiptJson;

    public JsonNode getSelectionReceiptJson() {
        return selectionReceiptJson==null?null:selectionReceiptJson.deepCopy();
    }

    public void recordSelectionReceipt(JsonNode receipt) {
        java.util.Objects.requireNonNull(receipt,"Selection receipt is required");
        if (selectionReceiptJson!=null && !selectionReceiptJson.equals(receipt)) {
            throw new IllegalArgumentException("A turn selection cannot be replaced");
        }
        selectionReceiptJson=receipt.deepCopy();
    }

    public enum Origin { USER, SCHEDULE_DELIVERY, SCHEDULE_CONFIRMATION }

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 32)
    private Origin origin = Origin.USER;

    public boolean isScheduledReminder() {
        return origin == Origin.SCHEDULE_DELIVERY;
    }

    public enum Status { PENDING, PROCESSING, COMPLETED, FAILED }

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private Status status;

    public String getStatus() {
        return status.name();
    }

    public Status status() {
        return status;
    }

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

    public ChatbotTurn(ChatbotConversation conversation, Long ownerId,
                                String idempotencyKey, String requestFingerprint,
                                String requestText, String selectionHandle, Instant deadlineAt) {
        this.conversation = conversation;
        this.ownerId = ownerId;
        this.idempotencyKey = idempotencyKey;
        this.requestFingerprint = requestFingerprint;
        this.requestText = requestText;
        this.selectionHandle = selectionHandle;
        this.deadlineAt = deadlineAt;
        this.status = Status.PENDING;
        this.generation = 1;
    }

    public String claim(Instant now, Instant leaseExpiry) {
        if (status == Status.COMPLETED || status == Status.FAILED) {
            return null;
        }
        if (status == Status.PROCESSING && leaseUntil != null && leaseUntil.isAfter(now)) {
            return null;
        }
        status = Status.PROCESSING;
        attemptToken = UUID.randomUUID().toString();
        leaseUntil = leaseExpiry;
        return attemptToken;
    }

    public boolean ownsAttempt(int requestedGeneration, String requestedToken, Instant now) {
        return status == Status.PROCESSING && generation == requestedGeneration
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
    public void discardAttemptPayload() {
        this.evidenceJson=null;
        this.attemptToken=null;
    }
    public void discardCompletedToken() {
        if (status != Status.COMPLETED) throw new IllegalArgumentException("Only completed attempt tokens may be discarded separately");
        this.attemptToken=null;
    }

    public void complete(JsonNode responseJson, Instant finishedAt) {
        this.selectionReceiptJson = null;
        this.responseJson = responseJson;
        this.status = Status.COMPLETED;
        this.finishedAt = finishedAt;
        this.leaseUntil = null;
        this.attemptToken = null;
    }
    public void completeScheduleOutput(Origin origin, JsonNode responseJson, Instant finishedAt) {
        if (origin == null || origin == Origin.USER || status != Status.PENDING) {
            throw new IllegalArgumentException("Invalid origin for completed schedule output");
        }
        this.origin = origin;
        complete(responseJson, finishedAt);
    }

    public void completeWithAuthorization(JsonNode responseJson,JsonNode authorizationJson,Instant finishedAt) {
        java.util.Objects.requireNonNull(authorizationJson,"Final authorization is required");
        complete(responseJson,finishedAt);
        this.evidenceJson=authorizationJson;
    }

    public void scheduleRetry(Instant deadlineAt) {
        generation++;
        status = Status.PENDING;
        attemptToken = null;
        leaseUntil = null;
        // Automatic attempts share the existing absolute budget. Only explicitRetry starts a new one.
        this.deadlineAt = deadlineAt.isBefore(this.deadlineAt)?deadlineAt:this.deadlineAt;
        this.evidenceJson = null;
    }

    public void failPermanently(Instant finishedAt) {
        status = Status.FAILED;
        leaseUntil = null;
        this.finishedAt = finishedAt;
        this.evidenceJson = null;
        this.attemptToken = null;
    }

    public void explicitRetry(String retryKey, Instant deadlineAt) {
        this.retryKey = retryKey;
        this.generation++;
        this.status = Status.PENDING;
        this.attemptToken = null;
        this.leaseUntil = null;
        this.deadlineAt = deadlineAt;
        this.evidenceJson = null;
        this.responseJson = null;
        this.finishedAt = null;
    }
}
