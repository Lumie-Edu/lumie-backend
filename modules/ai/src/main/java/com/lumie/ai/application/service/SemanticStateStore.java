package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.CandidateSet;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import org.springframework.stereotype.Component;

/** Serializes the authoritative aggregate state; callers hold the conversation write lock. */
@Component
public final class SemanticStateStore {
    public enum LoadStatus { FRESH, READY, RECONFIRM }
    public record Loaded(SemanticConversationState state, LoadStatus status) {}

    public Loaded load(ChatbotConversation conversation) {
        var root = conversation.getContextJson();
        long version = conversation.getContextVersion();
        if (root==null || root.isNull() || (root.isObject() && root.isEmpty())) {
            return new Loaded(SemanticConversationState.empty(version),LoadStatus.FRESH);
        }
        var json = root.path("semanticV2");
        if (json.isObject()) {
            try {
                var state = SemanticStorageJson.decode(json, SemanticConversationState.class);
                if (state.schemaVersion()==2 && state.contextVersion()==version) return new Loaded(state,LoadStatus.READY);
            } catch (IllegalArgumentException error) {
                // Invalid/legacy state supplies no authority. Raw state and resource labels are not logged.
            }
        }
        return new Loaded(SemanticConversationState.empty(version),LoadStatus.RECONFIRM);
    }
    public SemanticConversationState write(ChatbotConversation conversation, long expectedVersion,
            SemanticConversationState state) {
        return commit(conversation, expectedVersion, atVersion(state, expectedVersion + 1));
    }

    SemanticConversationState prepare(SemanticConversationState committed, SemanticConversationState draft) {
        return atVersion(draft, committed.contextVersion() + 1);
    }

    SemanticConversationState completePrepared(ChatbotConversation conversation, SemanticConversationState completed) {
        long preparedVersion = completed.contextVersion();
        return commit(conversation, preparedVersion - 1, atVersion(completed, preparedVersion + 1));
    }

    private SemanticConversationState commit(ChatbotConversation conversation, long expectedVersion,
            SemanticConversationState state) {
        if (conversation.getContextVersion() != expectedVersion) {
            throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT);
        }
        ObjectNode root = conversation.getContextJson() instanceof ObjectNode object
                ? object.deepCopy() : JsonNodeFactory.instance.objectNode();
        root.set("semanticV2", SemanticStorageJson.encode(state));
        conversation.commitContext(root, state.contextVersion());
        return state;
    }

    private static SemanticConversationState atVersion(SemanticConversationState state, long version) {
        var candidateSet = state.candidateSet();
        CandidateSet candidates = candidateSet == null ? null
                : new CandidateSet(candidateSet.id(), candidateSet.conversationId(), version, candidateSet.slot(),
                        candidateSet.expiresAt(), candidateSet.choices());
        return new SemanticConversationState(2, version, state.phase(), state.taskId(),
                state.activeTask(), state.selectedRefs(), state.pendingSlots(), candidates, state.continuation(),
                state.plans(), state.lastSuccessfulPlan(), state.referenceTask(), state.scopeMention(),
                state.pendingField());
    }
}
