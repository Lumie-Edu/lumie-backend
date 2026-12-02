package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lumie.ai.application.dto.SemanticJson;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.CandidateSet;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import org.springframework.stereotype.Component;

/** Serializes the authoritative aggregate state; callers hold the conversation write lock. */
@Component
public final class SemanticStateStore {
    public enum LoadStatus { FRESH, READY, RECONFIRM }
    public record Loaded(SemanticConversationState state, LoadStatus status) {}
    private final ObjectMapper mapper;

    public SemanticStateStore(ObjectMapper mapper) { this.mapper = SemanticJson.strictCopy(mapper); }

    public Loaded load(AcademyAssistantConversation conversation) {
        var root = conversation.getContextJson();
        long version = conversation.getContextVersion();
        if (root==null || root.isNull() || (root.isObject() && root.isEmpty())) {
            return new Loaded(SemanticConversationState.empty(version),LoadStatus.FRESH);
        }
        var json = root.path("semanticV2");
        if (json.isObject()) {
            try {
                var state = mapper.treeToValue(json,SemanticConversationState.class);
                if (state.schemaVersion()==2 && state.contextVersion()==version) return new Loaded(state,LoadStatus.READY);
            } catch (JsonProcessingException | IllegalArgumentException error) {
                // Invalid/legacy state supplies no authority. Raw state and resource labels are not logged.
            }
        }
        return new Loaded(SemanticConversationState.empty(version),LoadStatus.RECONFIRM);
    }
    public SemanticConversationState write(AcademyAssistantConversation conversation,long expectedVersion,SemanticConversationState state) {
        if (conversation.getContextVersion()!=expectedVersion) throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT);
        long nextVersion = expectedVersion+1;
        var candidateSet = state.candidateSet();
        CandidateSet candidates = candidateSet==null ? null : new CandidateSet(candidateSet.id(),candidateSet.conversationId(),nextVersion,
                candidateSet.slot(),candidateSet.expiresAt(),candidateSet.choices());
        var saved = new SemanticConversationState(2,nextVersion,state.phase(),state.taskId(),state.activeTask(),state.selectedRefs(),
                state.pendingSlots(),candidates,state.continuation(),state.plans(),state.lastSuccessfulPlan(),state.referenceTask(),state.scopeMention(),state.pendingField());
        ObjectNode root = conversation.getContextJson() instanceof ObjectNode object ? object.deepCopy() : mapper.createObjectNode();
        root.set("semanticV2",mapper.valueToTree(saved));
        conversation.updateContext(root);
        return saved;
    }
}
