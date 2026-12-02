package com.lumie.ai.domain.entity;

import com.lumie.common.domain.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import com.fasterxml.jackson.databind.JsonNode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "chatbot_conversations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatbotConversation extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private Long ownerId;

    @Column(name = "creation_key", nullable = false, length = 128, updatable = false)
    private String creationKey;

    @Column(name = "context_version", nullable = false)
    private long contextVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "context_json", columnDefinition = "jsonb")
    private JsonNode contextJson;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    public ChatbotConversation(Long ownerId, String creationKey, Instant expiresAt) {
        this.ownerId = ownerId;
        this.creationKey = creationKey;
        this.expiresAt = expiresAt;
    }

    public void advanceContextVersion() {
        contextVersion++;
    }

    public void updateContext(JsonNode contextJson) {
        commitContext(contextJson, contextVersion + 1);
    }

    public void commitContext(JsonNode contextJson, long nextVersion) {
        if (nextVersion <= contextVersion) {
            throw new IllegalArgumentException("Context version must advance");
        }
        this.contextJson = contextJson;
        contextVersion = nextVersion;
    }

    public void renewExpiration(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }
}
