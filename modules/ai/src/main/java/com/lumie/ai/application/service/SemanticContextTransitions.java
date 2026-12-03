package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticPendingField;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.ArrayList;
import java.util.UUID;

/** Pure transitions; the application service owns locking, persistence and authorization. */
public final class SemanticContextTransitions {
    private SemanticContextTransitions() {}

    public static SemanticConversationState resolved(SemanticConversationState current, List<ResolvedPlan> plans) {
        if (plans.size()>2 || plans.stream().map(ResolvedPlan::taskIndex).distinct().count()!=plans.size()) {
            throw new IllegalArgumentException("Invalid independent plan set");
        }
        for (var plan : plans) {
            if (plan.taskIndex()<0 || plan.taskIndex()>=current.activeTask().size()
                    || !plan.query().equals(current.activeTask().get(plan.taskIndex()))
                    || current.pendingSlots().stream().anyMatch(slot -> slot.taskIndex()==plan.taskIndex())) {
                throw new IllegalArgumentException("Prepared plan changed or did not resolve the requested task");
            }
            for (var binding : plan.resources()) {
                validateSlot(current,binding.slot());
                if (binding.slot().taskIndex()!=plan.taskIndex() || binding.resource().kind()!=kindFor(binding.slot().slot())) {
                    throw new IllegalArgumentException("Resource bound to a different plan slot");
                }
            }
            if (!plan.resources().stream().map(Binding::slot).toList().containsAll(SemanticTargetSlots.requiredSlots(plan.taskIndex(),plan.query()))) {
                throw new IllegalArgumentException("Plan has unresolved resource targets");
            }
        }
        Phase phase = current.candidateSet()!=null ? Phase.WAITING_FOR_SELECTION
                : !current.pendingSlots().isEmpty() ? Phase.WAITING_FOR_TARGET
                : plans.size()==current.activeTask().size() ? Phase.READY : Phase.RESOLVING;
        // Resolution is not a context mutation exposed to the user; retain candidate/version bindings.
        var confirmed=new java.util.LinkedHashMap<BindingKey,Binding>();
        current.selectedRefs().forEach(binding -> confirmed.put(bindingKey(binding),binding));
        plans.forEach(plan -> plan.resources().forEach(binding -> confirmed.put(bindingKey(binding),binding)));
        return new SemanticConversationState(2,current.contextVersion()+1,phase,current.taskId(),current.activeTask(),
                List.copyOf(confirmed.values()),current.pendingSlots(),reversion(current.candidateSet(),current.contextVersion()+1),
                current.continuation(),plans,current.lastSuccessfulPlan(),current.referenceTask(),current.scopeMention());
    }

    public static SemanticConversationState begin(SemanticConversationState current, List<SemanticQuery> requests) {
        return begin(current,requests,Scope.UNSPECIFIED);
    }
    public static SemanticConversationState begin(SemanticConversationState current,List<SemanticQuery> requests,Scope scopeMention) {
        if (requests.isEmpty() || requests.size() > 2) throw new IllegalArgumentException("Expected one or two independent requests");
        return new SemanticConversationState(2,current.contextVersion()+1,Phase.RESOLVING,UUID.randomUUID(),
                requests,List.of(),List.of(),null,null,List.of(),current.lastSuccessfulPlan(),referenceSnapshot(current),scopeMention);
    }
    static SemanticConversationState waitForCondition(SemanticConversationState current,SemanticQuery query,
            List<Binding> bindings,Scope mention,SemanticPendingField field) {
        if (!field.missing(query) || mention==Scope.OTHER || !conditionBindingsMatch(query,bindings)) {
            throw new IllegalArgumentException("Pending condition requires authorized query targets");
        }
        var previous=current.clarificationField();
        var begun=current;
        boolean multiInputDraft=query instanceof SemanticQuery.AssignmentAtomicRead
                || query instanceof SemanticQuery.ScheduleInputDraft;
        if (previous!=null && multiInputDraft && field.continuesDraft(previous)
                && current.activeTask().getFirst().getClass()==query.getClass()) {
            if ((mention!=Scope.UNSPECIFIED && mention!=current.scopeMention())
                    || !previous.resolves(current.activeTask().getFirst(),query)) {
                throw new IllegalArgumentException("Pending input cannot replace the existing request");
            }
            mention=current.scopeMention();
        } else {
            begun=begin(current,List.of(query),mention);
        }
        return new SemanticConversationState(2,begun.contextVersion(),Phase.WAITING_FOR_CONSTRAINT,
                begun.taskId(),List.of(query),bindings,List.of(),null,null,List.of(),
                begun.lastSuccessfulPlan(),begun.referenceTask(),mention,field);
    }

    public static SemanticConversationState resume(SemanticConversationState current,List<SemanticQuery> proposed,Scope mention) {
        if (current.phase()==Phase.WAITING_FOR_CONSTRAINT) return resumeCondition(current,proposed,mention);
        if (current.taskId()==null || proposed.size()!=current.activeTask().size() || current.candidateSet()!=null
                || (current.phase()!=Phase.WAITING_FOR_TARGET
                    && !(current.phase()==Phase.RESOLVING && !current.selectedRefs().isEmpty()))
                || (mention!=Scope.UNSPECIFIED && mention!=current.scopeMention())) {
            throw new IllegalArgumentException("Resume requires the pending task and its original scope");
        }
        if (current.phase()==Phase.WAITING_FOR_TARGET
                && current.activeTask().size()==1
                && current.activeTask().getFirst() instanceof SemanticQuery.DistinctStudents empty
                && empty.classes().isEmpty()
                && current.pendingSlots().equals(List.of(new PendingSlot(0,Slot.CLASSES,0)))
                && current.selectedRefs().isEmpty()
                && proposed.getFirst() instanceof SemanticQuery.DistinctStudents supplied
                && supplied.classes().size()>=2
                && supplied.classes().stream().allMatch(target -> !target.fromContext())
                && supplied.classes().stream().map(target -> target.name().toLowerCase(java.util.Locale.ROOT))
                        .distinct().count()==supplied.classes().size()) {
            return copy(current,Phase.RESOLVING,proposed,List.of(),List.of(),null);
        }
        var next=current;
        for (var slot:current.pendingSlots()) {
            var candidate=proposed.get(slot.taskIndex());
            var target=SemanticTargetSlots.targetAt(candidate,slot);
            if (target==null) continue;
            if (current.activeTask().get(slot.taskIndex()) instanceof SemanticQuery.DistinctStudents union
                    && union.classes().isEmpty()) {
                throw new IllegalArgumentException("An empty class group requires at least two named targets");
            }
            SemanticQuery.StudentTarget suppliedStudent=null;
            if (slot.slot()==Slot.STUDENT) {
                var originalStudent=studentAt(current.activeTask().get(slot.taskIndex()));
                suppliedStudent=studentAt(candidate);
                if (current.activeTask().get(slot.taskIndex()) instanceof SemanticQuery.StudentScores
                        && originalStudent!=null && originalStudent.name()!=null && suppliedStudent!=null
                        && suppliedStudent.className()!=null && !originalStudent.name().equals(suppliedStudent.name())) {
                    throw new IllegalArgumentException("A class qualifier cannot change the pending student");
                }
                if (originalStudent!=null && originalStudent.className()!=null
                        && !originalStudent.className().equals(suppliedStudent.className())) {
                    throw new IllegalArgumentException("Resume changed a known student class constraint");
                }
            }
            // Validate student query kinds/qualifiers before constructing the next state.
            next=supplyTarget(next,slot,target).orElseThrow(() -> new IllegalArgumentException("Invalid pending target"));
            if (slot.slot()==Slot.STUDENT) {
                var queries=new ArrayList<>(next.activeTask());
                var query=queries.get(slot.taskIndex());
                queries.set(slot.taskIndex(),query instanceof SemanticQuery.FindStudent
                        ?new SemanticQuery.FindStudent(suppliedStudent)
                        :new SemanticQuery.StudentScores(suppliedStudent,((SemanticQuery.StudentScores)query).exam(),((SemanticQuery.StudentScores)query).page()));
                next=copy(next,next.phase(),queries,next.selectedRefs(),next.pendingSlots(),null);
            }
        }
        if (!next.activeTask().equals(proposed)) throw new IllegalArgumentException("Resume changed the task or an existing constraint");
        return copy(next,unresolvedPhase(next.pendingSlots()),next.activeTask(),next.selectedRefs(),next.pendingSlots(),null);
    }

    static boolean addsStudentScoreClass(SemanticQuery pending, SemanticQuery proposed) {
        return pending instanceof SemanticQuery.StudentScores original
                && original.student()!=null && original.student().name()!=null
                && original.student().className()==null
                && proposed instanceof SemanticQuery.StudentScores qualified
                && qualified.student()!=null && qualified.student().className()!=null
                && original.equals(new SemanticQuery.StudentScores(
                        new SemanticQuery.StudentTarget(qualified.student().name(), qualified.student().fromContext(), null),
                        qualified.exam(), qualified.page()));
    }

    private static SemanticConversationState resumeCondition(SemanticConversationState current,
            List<SemanticQuery> proposed,Scope mention) {
        var field=current.clarificationField();
        if (field==null || current.taskId()==null || current.scopeMention()==Scope.OTHER
                || (mention!=Scope.UNSPECIFIED && mention!=current.scopeMention())
                || proposed.size()!=1 || !current.pendingSlots().isEmpty() || current.candidateSet()!=null) {
            throw new IllegalArgumentException("Resume requires one authorized pending condition");
        }
        var supplied=proposed.getFirst();
        var pending=current.activeTask().getFirst();
        if (!field.resolves(pending,supplied) || !conditionBindingsMatch(pending,current.selectedRefs())
                || (supplied instanceof SemanticQuery.AssignmentAtomicRead assignment && assignment.missingField()!=null)) {
            throw new IllegalArgumentException("Resume can only supply the missing condition");
        }
        return copy(current,Phase.RESOLVING,proposed,current.selectedRefs(),List.of(),null);
    }

    private static boolean conditionBindingsMatch(SemanticQuery query,List<Binding> bindings) {
        var required=SemanticTargetSlots.requiredSlots(0,query);
        return bindings.size()==required.size()
                && bindings.stream().map(Binding::slot).distinct().count()==required.size()
                && bindings.stream().allMatch(binding -> required.contains(binding.slot())
                        && binding.resource().kind()==kindFor(binding.slot().slot()));
    }

    private static SemanticQuery.StudentTarget studentAt(SemanticQuery query) {
        return switch(query) {
            case SemanticQuery.FindStudent student -> student.student();
            case SemanticQuery.StudentScores scores -> scores.student();
            default -> throw new IllegalArgumentException("Student slot requires a student query");
        };
    }
    public static SemanticConversationState refine(SemanticConversationState current,List<SemanticQuery> proposed,Scope mention) {
        if (current.taskId()==null || current.activeTask().isEmpty() || proposed.size()!=current.activeTask().size()
                || (mention!=Scope.UNSPECIFIED && mention!=current.scopeMention())) {
            throw new IllegalArgumentException("Refinement requires the current task and original scope");
        }
        var next=current;
        boolean hasScorePredicate=false;
        for (int index=0;index<proposed.size();index++) {
            var query=proposed.get(index);
            if (query instanceof SemanticQuery.ExamStatistics exam && exam.scorePredicate()!=null) {
                next=refineScore(next,index,exam.scorePredicate());
                hasScorePredicate=true;
            }
        }
        if (!hasScorePredicate || !next.activeTask().equals(proposed)) {
            throw new IllegalArgumentException("Refinement changed a target, cohort or unsupported condition");
        }
        // Re-resolve waiting slots and issue fresh candidate/plan identities under current authorization.
        return copy(next,Phase.RESOLVING,next.activeTask(),next.selectedRefs(),List.of(),null);
    }

    public static SemanticConversationState repeat(SemanticConversationState current,List<SemanticQuery> proposed,Scope mention) {
        requireSameTask(current,proposed,mention);
        return copy(current,Phase.RESOLVING,current.activeTask(),current.selectedRefs(),List.of(),null);
    }
    public static SemanticConversationState exhaustedPage(SemanticConversationState current,List<SemanticQuery> proposed,Scope mention) {
        requireSameTask(current,proposed,mention);
        if (current.continuation()!=null) throw new IllegalArgumentException("Unverified continuation cannot authorize a page read");
        return copy(current,current.phase(),current.activeTask(),current.selectedRefs(),current.pendingSlots(),current.candidateSet());
    }
    private static void requireSameTask(SemanticConversationState current,List<SemanticQuery> proposed,Scope mention) {
        if (current.taskId()==null || current.activeTask().isEmpty() || !current.activeTask().equals(proposed)
                || (mention!=Scope.UNSPECIFIED && mention!=current.scopeMention())) {
            throw new IllegalArgumentException("Continuation requires the exact current task and original scope");
        }
    }

    public static SemanticConversationState waitForTarget(SemanticConversationState current, PendingSlot slot) {
        validateSlot(current,slot);
        var pending = new ArrayList<>(current.pendingSlots());
        if (!pending.contains(slot)) pending.add(slot);
        return copy(current,Phase.WAITING_FOR_TARGET,current.activeTask(),current.selectedRefs(),pending,null);
    }
    public static Optional<SemanticConversationState> supplyTarget(SemanticConversationState current, PendingSlot slot, SemanticQuery.Target target) {
        if (!current.pendingSlots().contains(slot)) return Optional.empty();
        var updated = SemanticTargetSlots.replaceTarget(current.activeTask().get(slot.taskIndex()),slot,target);
        if (updated == null) return Optional.empty();
        var queries = new ArrayList<>(current.activeTask());
        queries.set(slot.taskIndex(),updated);
        var pending = current.pendingSlots().stream().filter(item -> !item.equals(slot)).toList();
        var bindings = current.selectedRefs().stream().filter(item -> !item.slot().equals(slot)).toList();
        return Optional.of(copy(current,unresolvedPhase(pending),queries,bindings,pending,null));
    }
    public static SemanticConversationState refineScore(SemanticConversationState current, int taskIndex, SemanticQuery.ScorePredicate predicate) {
        if (predicate==null || taskIndex < 0 || taskIndex >= current.activeTask().size()
                || !(current.activeTask().get(taskIndex) instanceof SemanticQuery.ExamStatistics exam)) {
            throw new IllegalArgumentException("Score refinement requires an existing exam statistics task");
        }
        var queries = new ArrayList<>(current.activeTask());
        queries.set(taskIndex,new SemanticQuery.ExamStatistics(exam.exam(),exam.classScope(),predicate));
        return copy(current,unresolvedPhase(current.pendingSlots()),queries,current.selectedRefs(),current.pendingSlots(),null);
    }
    public static SemanticConversationState waitForSelection(SemanticConversationState current, long conversationId, PendingSlot slot, List<Choice> choices, Instant expiresAt) {
        validateSlot(current,slot);
        if (choices.isEmpty() || choices.size()>20 || choices.stream().map(Choice::handle).distinct().count()!=choices.size()) {
            throw new IllegalArgumentException("Invalid candidate set");
        }
        if (choices.stream().anyMatch(choice -> choice.handle()==null || choice.handle().isBlank()
                || choice.handle().length()>128 || choice.resource().kind()!=kindFor(slot.slot()))) {
            throw new IllegalArgumentException("Candidate does not match requested resource slot");
        }
        var pending = new ArrayList<>(current.pendingSlots());
        if (!pending.contains(slot)) pending.add(slot);
        var candidates = new CandidateSet(UUID.randomUUID(),conversationId,current.contextVersion()+1,slot,expiresAt,choices);
        return copy(current,Phase.WAITING_FOR_SELECTION,current.activeTask(),current.selectedRefs(),pending,candidates);
    }
    public static Optional<SemanticConversationState> choose(SemanticConversationState current, long conversationId, long submittedVersion, String handle, Instant now) {
        var candidates = current.candidateSet();
        if (candidates == null || candidates.conversationId()!=conversationId
                || current.contextVersion()!=submittedVersion || candidates.contextVersion()!=submittedVersion
                || !candidates.expiresAt().isAfter(now)) return Optional.empty();
        var choice = candidates.choices().stream().filter(item -> item.handle().equals(handle)).findFirst();
        if (choice.isEmpty() || choice.get().resource().kind()!=kindFor(candidates.slot().slot())) return Optional.empty();
        var bindings = new ArrayList<>(current.selectedRefs().stream().filter(item -> !item.slot().equals(candidates.slot())).toList());
        bindings.add(new Binding(candidates.slot(),choice.get().resource()));
        var pending = current.pendingSlots().stream().filter(item -> !item.equals(candidates.slot())).toList();
        return Optional.of(copy(current,unresolvedPhase(pending),current.activeTask(),bindings,pending,null));
    }

    private static Phase unresolvedPhase(List<PendingSlot> pending) {
        return pending.isEmpty() ? Phase.RESOLVING : Phase.WAITING_FOR_TARGET;
    }

    private static SemanticConversationState copy(SemanticConversationState current, Phase phase,
            List<SemanticQuery> queries,List<Binding> bindings,List<PendingSlot> pending,CandidateSet candidates) {
        // Every mutation invalidates executable plans and page continuations. Resolution and ACL run again.
        return new SemanticConversationState(2,current.contextVersion()+1,phase,current.taskId(),queries,
                bindings,pending,candidates,null,List.of(),current.lastSuccessfulPlan(),current.referenceTask(),current.scopeMention());
    }

    private record BindingKey(PendingSlot slot,Kind kind,long resourceId) {}
    private static BindingKey bindingKey(Binding binding) {
        return new BindingKey(binding.slot(),binding.resource().kind(),binding.resource().id());
    }

    private static ReferenceTask referenceSnapshot(SemanticConversationState current) {
        // Only this task supplies context. Never fall back across a failed or unresolved newer task.
        var bindings=new java.util.LinkedHashMap<BindingKey,Binding>();
        current.plans().forEach(plan -> plan.resources().forEach(binding -> bindings.put(bindingKey(binding),binding)));
        current.selectedRefs().forEach(binding -> bindings.put(bindingKey(binding),binding));
        return new ReferenceTask(current.taskId(),List.copyOf(bindings.values()));
    }

    static void validateSlot(SemanticConversationState state, PendingSlot slot) {
        if (slot.taskIndex()<0 || slot.taskIndex()>=state.activeTask().size() || slot.ordinal()<0 || slot.ordinal()>=10) {
            throw new IllegalArgumentException("Invalid task slot");
        }
        var query = state.activeTask().get(slot.taskIndex());
        if (!SemanticTargetSlots.requiredSlots(slot.taskIndex(), query).contains(slot) && !SemanticTargetSlots.allowsAdditionalSlot(query, slot)) {
            throw new IllegalArgumentException("Slot is not part of the requested metric");
        }
    }

    static Kind kindFor(Slot slot) {
        return switch (slot) {
            case STUDENT -> Kind.STUDENT;
            case EXAM -> Kind.EXAM;
            case ASSIGNMENT -> Kind.ASSIGNMENT;
            case CLASS,CLASSES,CLASS_SCOPE -> Kind.CLASS;
            case ANNOUNCEMENT -> Kind.ANNOUNCEMENT;
            case QNA -> Kind.QNA;
            case GRADING_JOB -> Kind.GRADING_JOB;
            case REPORT_JOB -> Kind.REPORT_JOB;
        };
    }

    private static CandidateSet reversion(CandidateSet candidates,long version) {
        return candidates==null ? null : new CandidateSet(candidates.id(),candidates.conversationId(),version,
                candidates.slot(),candidates.expiresAt(),candidates.choices());
    }

}
