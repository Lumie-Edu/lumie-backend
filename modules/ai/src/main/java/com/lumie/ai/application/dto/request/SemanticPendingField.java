package com.lumie.ai.application.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;

/** A condition the user can supply without replacing the authorized query. */
public enum SemanticPendingField {
    @JsonProperty("score") SCORE,
    @JsonProperty("max_score") MAX_SCORE,
    @JsonProperty("scale") SCALE,
    @JsonProperty("score_predicate") SCORE_PREDICATE,
    @JsonProperty("min_age_hours") MIN_AGE_HOURS,
    @JsonProperty("active_staff_only") ACTIVE_STAFF_ONLY,
    @JsonProperty("tenant_read_detail") TENANT_READ_DETAIL,
    @JsonProperty("auth_read_detail") AUTH_READ_DETAIL,
    @JsonProperty("assignment_ref") ASSIGNMENT_REF,
    @JsonProperty("assignment_name") ASSIGNMENT_NAME,
    @JsonProperty("assignment_as_of") ASSIGNMENT_AS_OF,
    @JsonProperty("assignment_student_ref") ASSIGNMENT_STUDENT_REF,
    @JsonProperty("schedule_day") SCHEDULE_DAY,
    @JsonProperty("schedule_time") SCHEDULE_TIME,
    @JsonProperty("schedule_text") SCHEDULE_TEXT;

    public boolean assignmentInput() {
        return this==ASSIGNMENT_REF || this==ASSIGNMENT_AS_OF || this==ASSIGNMENT_STUDENT_REF;
    }

    private boolean scheduleInput() {
        return this==SCHEDULE_DAY || this==SCHEDULE_TIME || this==SCHEDULE_TEXT;
    }

    public boolean continuesDraft(SemanticPendingField previous) {
        return (assignmentInput() && previous.assignmentInput())
                || (scheduleInput() && previous.scheduleInput());
    }

    public boolean accepts(SemanticQuery query) {
        return switch (query) {
            case SemanticQuery.ExamGradeProjection grade -> (this==SCORE || this==MAX_SCORE || this==SCALE)
                    && named(grade.exam());
            case SemanticQuery.ExamStatistics stats -> this==SCORE_PREDICATE
                    && named(stats.exam()) && stats.classScope().stream().allMatch(SemanticPendingField::named);
            case SemanticQuery.QnaUnanswered ignored -> this==MIN_AGE_HOURS;
            case SemanticQuery.ActiveStaffCount count -> this==ACTIVE_STAFF_ONLY && count.activeOnly();
            case SemanticQuery.CurrentTenantIdentity ignored -> this==TENANT_READ_DETAIL;
            case SemanticQuery.CurrentAccountDetails ignored -> this==AUTH_READ_DETAIL;
            case SemanticQuery.AssignmentAtomicRead ignored -> assignmentInput();
            case SemanticQuery.AssignmentRecipientEligibility queryWithTargets ->
                    this==ASSIGNMENT_NAME && queryWithTargets.className()!=null && queryWithTargets.studentName()!=null;
            case SemanticQuery.AssignmentScoreComparison score ->
                    this==ASSIGNMENT_NAME && score.studentName()!=null;
            case SemanticQuery.AssignmentUnsubmittedHistory history ->
                    this==ASSIGNMENT_AS_OF && history.assignmentName()!=null;
            case SemanticQuery.ScheduleInputDraft ignored -> scheduleInput();
            default -> false;
        };
    }

    public boolean missing(SemanticQuery query) {
        if (query instanceof SemanticQuery.AssignmentAtomicRead assignment) return assignment.missingField()==this;
        if (query instanceof SemanticQuery.ScheduleInputDraft draft) return draft.missingField()==this;
        return accepts(query) && query.equals(without(query));
    }

    public boolean resolves(SemanticQuery pending,SemanticQuery supplied) {
        if (this==TENANT_READ_DETAIL) {
            return pending instanceof SemanticQuery.CurrentTenantIdentity
                    && (supplied instanceof SemanticQuery.CurrentTenantIdentity
                    || supplied instanceof SemanticQuery.CurrentTenantBranding);
        }
        if (this==AUTH_READ_DETAIL) {
            return pending instanceof SemanticQuery.CurrentAccountDetails before && before.projection()==null
                    && supplied instanceof SemanticQuery.CurrentAccountDetails after && after.projection()!=null;
        }
        if (scheduleInput() && pending instanceof SemanticQuery.ScheduleInputDraft
                && supplied instanceof SemanticQuery.SchedulePreview preview && preview.text()!=null) {
            supplied=new SemanticQuery.ScheduleInputDraft(preview.dayOfWeek(),preview.hour(),preview.minute(),preview.text());
        }
        if (!accepts(supplied)) return false;
        // The typed Staff proposal is held until an explicit confirmation; its query has no nullable inputs.
        if (this==ACTIVE_STAFF_ONLY) return pending.equals(supplied);
        return !missing(supplied) && pending.equals(without(supplied));
    }

    public SemanticQuery without(SemanticQuery query) {
        if (!accepts(query)) throw new IllegalArgumentException("Unsupported pending condition");
        if (query instanceof SemanticQuery.ExamGradeProjection grade) {
            return new SemanticQuery.ExamGradeProjection(grade.exam(),grade.gradingType(),
                    this==SCALE?null:grade.scale(),this==SCORE?null:grade.score(),
                    this==MAX_SCORE?null:grade.maxScore());
        }
        if (query instanceof SemanticQuery.ExamStatistics stats) {
            return new SemanticQuery.ExamStatistics(stats.exam(),stats.classScope(),null);
        }
        if (query instanceof SemanticQuery.QnaUnanswered unanswered) {
            return new SemanticQuery.QnaUnanswered(null,unanswered.countOnly());
        }
        if (query instanceof SemanticQuery.CurrentAccountDetails) return new SemanticQuery.CurrentAccountDetails(null);
        if (query instanceof SemanticQuery.ScheduleInputDraft draft) {
            return new SemanticQuery.ScheduleInputDraft(this==SCHEDULE_DAY?null:draft.dayOfWeek(),
                    this==SCHEDULE_TIME?null:draft.hour(),this==SCHEDULE_TIME?null:draft.minute(),
                    this==SCHEDULE_TEXT?null:draft.text());
        }
        if (query instanceof SemanticQuery.AssignmentAtomicRead assignment) {
            return new SemanticQuery.AssignmentAtomicRead(assignment.operation(),
                    this==ASSIGNMENT_REF?null:assignment.assignmentRef(),
                    this==ASSIGNMENT_STUDENT_REF?null:assignment.studentRef(),
                    this==ASSIGNMENT_AS_OF?null:assignment.asOf());
        }
        if (query instanceof SemanticQuery.AssignmentRecipientEligibility eligibility) {
            return new SemanticQuery.AssignmentRecipientEligibility(null,eligibility.studentName(),eligibility.className());
        }
        if (query instanceof SemanticQuery.AssignmentScoreComparison score) {
            return new SemanticQuery.AssignmentScoreComparison(null,score.studentName());
        }
        if (query instanceof SemanticQuery.AssignmentUnsubmittedHistory history) {
            return new SemanticQuery.AssignmentUnsubmittedHistory(history.assignmentName(),null);
        }
        // These queries are held until the user confirms or selects an allowed read.
        return query;
    }

    private static boolean named(SemanticQuery.Target target) {
        return target!=null && !target.fromContext();
    }
}
