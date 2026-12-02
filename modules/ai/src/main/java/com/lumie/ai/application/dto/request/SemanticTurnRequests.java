package com.lumie.ai.application.dto.request;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

/** V2 wire requests contain references/semantics, never caller-supplied facts or authority. */
public final class SemanticTurnRequests {
    private SemanticTurnRequests() {}
    public enum Mode {
        @JsonProperty("new") NEW, @JsonProperty("resume") RESUME, @JsonProperty("refine") REFINE,
        @JsonProperty("repeat") REPEAT, @JsonProperty("next_page") NEXT_PAGE
    }
    public enum Scope { @JsonProperty("current") CURRENT, @JsonProperty("other") OTHER, @JsonProperty("unspecified") UNSPECIFIED }
    public enum Template {
        @JsonProperty("evidence") EVIDENCE, @JsonProperty("clarification") CLARIFICATION,
        @JsonProperty("unsupported") UNSUPPORTED, @JsonProperty("limited") LIMITED, @JsonProperty("unavailable") UNAVAILABLE,
        @JsonProperty("draft_cancelled") DRAFT_CANCELLED,
        @JsonProperty("review_delete_needs_selection") REVIEW_DELETE_NEEDS_SELECTION
    }
    public record Claim(@NotNull UUID eventId,@NotNull @Min(1) Integer generation) {}
    public record Selection(@NotNull @Min(1) Integer generation,@NotBlank String attemptToken,
            @NotNull @Min(0) Long contextVersion,@NotBlank @Size(max=128) String handle) {}
    public enum IdentityKind {
        @JsonProperty("student") STUDENT, @JsonProperty("class") CLASS,
        @JsonProperty("exam") EXAM, @JsonProperty("assignment") ASSIGNMENT
    }
    public record IdentityLookup(@NotNull IdentityKind kind,@NotBlank @Size(max=200) String text) {}
    public record IdentityHints(@NotNull @Min(1) Integer generation,@NotBlank String attemptToken,
            @NotNull @Min(0) Long contextVersion,@NotNull @Size(min=1,max=44) List<@NotNull @Valid IdentityLookup> lookups) {
        public IdentityHints { if (lookups!=null) lookups=List.copyOf(lookups); }
    }
    public enum Disposition {
        @JsonProperty("reset_task") RESET_TASK, @JsonProperty("keep_pending") KEEP_PENDING,
        @JsonProperty("wait_for_condition") WAIT_FOR_CONDITION
    }
    public enum ClarificationField {
        @JsonProperty("target") TARGET, @JsonProperty("period") PERIOD, @JsonProperty("condition") CONDITION
    }
    public record Conclude(@NotNull @Min(1) Integer generation,@NotBlank String attemptToken,
            @NotNull @Min(0) Long contextVersion,@NotBlank @Size(max=128) String completionId,
            @NotNull Template templateCode,@NotNull Scope scope,@NotNull Disposition disposition,
            @Size(max=3) List<ClarificationField> clarificationFields,
            @JsonInclude(JsonInclude.Include.NON_NULL) @Valid SemanticQuery pendingQuery,
            @JsonInclude(JsonInclude.Include.NON_NULL) SemanticPendingField pendingField) {
        public Conclude {
            if (templateCode==Template.EVIDENCE) throw new IllegalArgumentException("No-read conclusion cannot accept facts");
            clarificationFields=clarificationFields==null?List.of():List.copyOf(clarificationFields);
            if (clarificationFields.size()>3 || clarificationFields.stream().distinct().count()!=clarificationFields.size()
                    || (!clarificationFields.isEmpty() && templateCode!=Template.CLARIFICATION)) {
                throw new IllegalArgumentException("Distinct missing fields belong only to a clarification");
            }
            clarificationFields=clarificationFields.stream().sorted().toList();
            var field=pendingField==null?SemanticPendingField.SCORE:pendingField;
            if ((disposition==Disposition.WAIT_FOR_CONDITION)!=(pendingQuery!=null)
                    || (pendingQuery==null && pendingField!=null)
                    || (pendingQuery!=null && (templateCode!=Template.CLARIFICATION || scope==Scope.OTHER
                    || !field.missing(pendingQuery)))) {
                throw new IllegalArgumentException("A pending clarification requires a supported read and a typed missing condition");
            }
        }
        public Conclude(Integer generation,String attemptToken,Long contextVersion,String completionId,
                Template templateCode,Scope scope,Disposition disposition,List<ClarificationField> clarificationFields) {
            this(generation,attemptToken,contextVersion,completionId,templateCode,scope,disposition,clarificationFields,null,null);
        }
        public Conclude(Integer generation,String attemptToken,Long contextVersion,String completionId,
                Template templateCode,Scope scope,Disposition disposition) {
            this(generation,attemptToken,contextVersion,completionId,templateCode,scope,disposition,List.of());
        }
    }
    public record Prepare(@NotNull @Min(1) Integer generation,@NotBlank String attemptToken,
            @NotNull @Min(0) Long contextVersion,@NotNull Mode mode,@NotNull Scope scope,
            @NotNull @Size(min=1,max=2) List<@Valid SemanticQuery> queries) {
        public Prepare { if (queries!=null) queries=List.copyOf(queries); }
    }
    public record Read(@NotNull @Min(1) Integer generation,@NotBlank String attemptToken,
            @NotNull @Min(0) Long contextVersion,@NotNull UUID planId,@NotNull @Valid SemanticQuery query,
            @NotBlank @Size(max=128) String lookupId) {}
    public record Complete(@NotNull Long turnId,@NotNull @Min(1) Integer generation,@NotBlank String attemptToken,
            @NotBlank @Size(max=128) String completionId,@NotBlank String outcome,
            @NotNull @Size(max=2) List<String> evidenceIds,@NotNull Template templateCode,@Size(max=300) String message) {
        public Complete { if (evidenceIds!=null) evidenceIds=List.copyOf(evidenceIds); }
    }
}
