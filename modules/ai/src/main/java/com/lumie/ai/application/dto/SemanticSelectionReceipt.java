package com.lumie.ai.application.dto;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.Binding;
import java.util.Objects;
import java.util.UUID;

/** Private turn checkpoint, independent of generation-scoped evidence and never model input. */
public record SemanticSelectionReceipt(int schemaVersion,UUID taskId,UUID candidateSetId,
        long sourceContextVersion,long appliedContextVersion,String handle,SemanticQuery query,Binding binding) {
    public SemanticSelectionReceipt {
        if (schemaVersion!=1 || sourceContextVersion<0 || appliedContextVersion!=sourceContextVersion+1
                || handle==null || handle.isBlank() || handle.length()>128) throw new IllegalArgumentException("Invalid selection receipt");
        Objects.requireNonNull(taskId);Objects.requireNonNull(candidateSetId);
        Objects.requireNonNull(query);Objects.requireNonNull(binding);
        Objects.requireNonNull(binding.slot());Objects.requireNonNull(binding.resource());
    }
}
