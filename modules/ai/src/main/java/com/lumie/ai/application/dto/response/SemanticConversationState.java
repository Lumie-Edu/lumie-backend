package com.lumie.ai.application.dto.response;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticPendingField;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Backend-owned state. Canonical resources and candidate mappings are never model input. */
public record SemanticConversationState(
        int schemaVersion, long contextVersion, Phase phase, UUID taskId,
        List<SemanticQuery> activeTask, List<Binding> selectedRefs,
        List<PendingSlot> pendingSlots, CandidateSet candidateSet,
        Continuation continuation, List<ResolvedPlan> plans, List<ResolvedPlan> lastSuccessfulPlan,
        @JsonProperty(required=true) ReferenceTask referenceTask,
        @JsonProperty(required=true) Scope scopeMention,
        @JsonInclude(JsonInclude.Include.NON_NULL) SemanticPendingField pendingField) {
    public enum Phase { IDLE, RESOLVING, WAITING_FOR_TARGET, WAITING_FOR_SELECTION, WAITING_FOR_CONSTRAINT, READY, COMPLETED }
    public enum Kind { STUDENT, EXAM, ASSIGNMENT, CLASS, ANNOUNCEMENT, QNA, GRADING_JOB, REPORT_JOB }
    public enum Slot { STUDENT, EXAM, ASSIGNMENT, CLASS, CLASSES, CLASS_SCOPE, ANNOUNCEMENT, QNA, GRADING_JOB, REPORT_JOB }
    public record Resource(Kind kind, long id, String label, List<String> disambiguators,List<Long> disclosedClassIds) {
        public Resource {
            java.util.Objects.requireNonNull(kind,"Canonical resource kind is required");
            java.util.Objects.requireNonNull(label,"Canonical resource display name is required");
            if (id<=0) throw new IllegalArgumentException("Canonical resource ID must be positive");
            disambiguators = List.copyOf(disambiguators);
            disclosedClassIds=disclosedClassIds==null?List.of():List.copyOf(disclosedClassIds);
            if (disclosedClassIds.stream().anyMatch(value -> value<=0)
                    || disclosedClassIds.stream().distinct().count()!=disclosedClassIds.size()) throw new IllegalArgumentException("Invalid display class provenance");
        }
        public Resource(Kind kind,long id,String label,List<String> disambiguators) { this(kind,id,label,disambiguators,List.of()); }
    }
    /** Targets confirmed in the immediately preceding task, independently of numeric read success. */
    public record ReferenceTask(UUID taskId,List<Binding> bindings) {
        public ReferenceTask {
            bindings=List.copyOf(bindings);
            if (taskId==null && !bindings.isEmpty()) throw new IllegalArgumentException("References require a source task");
        }
        public static ReferenceTask empty() { return new ReferenceTask(null,List.of()); }
    }
    public record PendingSlot(int taskIndex, Slot slot, int ordinal) {}
    public record Binding(PendingSlot slot, Resource resource) {}
    public record Choice(String handle, Resource resource) {}
    public record CandidateSet(UUID id, long conversationId, long contextVersion,
                               PendingSlot slot, Instant expiresAt, List<Choice> choices) {
        public CandidateSet { choices = List.copyOf(choices); }
    }
    public record Continuation(int taskIndex, int nextPage, Instant expiresAt) {}
    public record AuthorizationStamp(long tenantId, long actorId, String role, List<Long> classIds) {
        public AuthorizationStamp { classIds = List.copyOf(classIds); }
    }
    public record ResolvedPlan(UUID id, int taskIndex, SemanticQuery query, List<Binding> resources,
                               String population, AuthorizationStamp authorization) {
        public ResolvedPlan { resources = List.copyOf(resources); }
    }

    public SemanticConversationState(int schemaVersion,long contextVersion,Phase phase,UUID taskId,
            List<SemanticQuery> activeTask,List<Binding> selectedRefs,List<PendingSlot> pendingSlots,
            CandidateSet candidateSet,Continuation continuation,List<ResolvedPlan> plans,
            List<ResolvedPlan> lastSuccessfulPlan,ReferenceTask referenceTask,Scope scopeMention) {
        this(schemaVersion,contextVersion,phase,taskId,activeTask,selectedRefs,pendingSlots,candidateSet,
                continuation,plans,lastSuccessfulPlan,referenceTask,scopeMention,null);
    }

    public SemanticPendingField clarificationField() {
        if (phase!=Phase.WAITING_FOR_CONSTRAINT) return null;
        var field=pendingField==null?SemanticPendingField.SCORE:pendingField;
        return activeTask.size()==1 && field.missing(activeTask.getFirst())?field:null;
    }

    public SemanticConversationState {
        java.util.Objects.requireNonNull(scopeMention,"Scope provenance is required");
        java.util.Objects.requireNonNull(referenceTask,"Reference provenance is required");
        activeTask = List.copyOf(activeTask);
        selectedRefs = List.copyOf(selectedRefs);
        pendingSlots = List.copyOf(pendingSlots);
        plans = List.copyOf(plans);
        lastSuccessfulPlan = List.copyOf(lastSuccessfulPlan);
        if (pendingField!=null && (phase!=Phase.WAITING_FOR_CONSTRAINT || activeTask.size()!=1
                || !pendingField.missing(activeTask.getFirst()))) {
            throw new IllegalArgumentException("Pending condition does not belong to this state");
        }
    }

    public static SemanticConversationState empty(long version) {
        return new SemanticConversationState(2, version, Phase.IDLE, null,
                List.of(), List.of(), List.of(), null, null, List.of(), List.of(), ReferenceTask.empty(), Scope.UNSPECIFIED);
    }
}
