package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class SemanticTransitionBoundaryMatrixTest {
    private static final SemanticQuery.Target A=new SemanticQuery.Target("A",false);
    private static final SemanticQuery.Target B=new SemanticQuery.Target("B",false);
    private static final SemanticQuery.Target E=new SemanticQuery.Target("E",false);
    private static final SemanticQuery.StudentTarget S=new SemanticQuery.StudentTarget("student",false,"class qualifier");
    private static final AuthorizationStamp AUTH=new AuthorizationStamp(7,41,"OWNER",List.of());
    private record TargetCase(SemanticQuery pending,SemanticQuery supplied,PendingSlot slot,List<Binding> references) {}
    static Stream<TargetCase> targetCases() {
        return Stream.of(
            new TargetCase(new SemanticQuery.FindStudent(null),new SemanticQuery.FindStudent(S),new PendingSlot(0,Slot.STUDENT,0),List.of(binding(Slot.STUDENT,0,Kind.STUDENT))),
            new TargetCase(new SemanticQuery.StudentScores(null,E,2),new SemanticQuery.StudentScores(S,E,2),new PendingSlot(0,Slot.STUDENT,0),List.of(binding(Slot.STUDENT,0,Kind.STUDENT),binding(Slot.EXAM,0,Kind.EXAM))),
            new TargetCase(new SemanticQuery.StudentScores(S,null,1),new SemanticQuery.StudentScores(S,E,1),new PendingSlot(0,Slot.EXAM,0),List.of(binding(Slot.STUDENT,0,Kind.STUDENT),binding(Slot.EXAM,0,Kind.EXAM))),
            new TargetCase(new SemanticQuery.FindExam(null),new SemanticQuery.FindExam(E),new PendingSlot(0,Slot.EXAM,0),List.of(binding(Slot.EXAM,0,Kind.EXAM))),
            new TargetCase(new SemanticQuery.ExamStatistics(E,List.of(),new SemanticQuery.ScorePredicate("lt",80)),new SemanticQuery.ExamStatistics(E,List.of(A),new SemanticQuery.ScorePredicate("lt",80)),new PendingSlot(0,Slot.CLASS_SCOPE,0),List.of(binding(Slot.EXAM,0,Kind.EXAM),binding(Slot.CLASS_SCOPE,0,Kind.CLASS))),
            new TargetCase(new SemanticQuery.FindAssignment(null),new SemanticQuery.FindAssignment(A),new PendingSlot(0,Slot.ASSIGNMENT,0),List.of(binding(Slot.ASSIGNMENT,0,Kind.ASSIGNMENT))),
            new TargetCase(new SemanticQuery.SubmissionStatistics(null,true),new SemanticQuery.SubmissionStatistics(A,true),new PendingSlot(0,Slot.ASSIGNMENT,0),List.of(binding(Slot.ASSIGNMENT,0,Kind.ASSIGNMENT))),
            new TargetCase(new SemanticQuery.ClassMembers(null,2),new SemanticQuery.ClassMembers(A,2),new PendingSlot(0,Slot.CLASS,0),List.of(binding(Slot.CLASS,0,Kind.CLASS))),
            new TargetCase(new SemanticQuery.DistinctStudents(List.of()),new SemanticQuery.DistinctStudents(List.of(A,B)),new PendingSlot(0,Slot.CLASSES,0),List.of(binding(Slot.CLASSES,0,Kind.CLASS),binding(Slot.CLASSES,1,Kind.CLASS))),
            new TargetCase(new SemanticQuery.DistinctStudents(List.of(A)),new SemanticQuery.DistinctStudents(List.of(A,B)),new PendingSlot(0,Slot.CLASSES,1),List.of(binding(Slot.CLASSES,0,Kind.CLASS),binding(Slot.CLASSES,1,Kind.CLASS))),
            new TargetCase(new SemanticQuery.DistinctStudents(List.of(A,A)),new SemanticQuery.DistinctStudents(List.of(A,B)),new PendingSlot(0,Slot.CLASSES,1),List.of(binding(Slot.CLASSES,0,Kind.CLASS),binding(Slot.CLASSES,1,Kind.CLASS)))
        );
    }
    @ParameterizedTest @MethodSource("targetCases")
    void resumeFillsOnlyTheDeclaredSlotAndRetainsEveryOtherParameter(TargetCase example) {
        var initial=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(example.pending()),Scope.CURRENT);
        var waiting=SemanticContextTransitions.waitForTarget(initial,example.slot());
        var resumed=SemanticContextTransitions.resume(waiting,List.of(example.supplied()),Scope.UNSPECIFIED);
        assertThat(resumed.activeTask()).containsExactly(example.supplied());
        assertThat(resumed.taskId()).isEqualTo(waiting.taskId());assertThat(resumed.scopeMention()).isEqualTo(Scope.CURRENT);
        assertThat(resumed.pendingSlots()).isEmpty();assertThat(resumed.plans()).isEmpty();
        assertThat(SemanticContextTransitions.resume(waiting,List.of(example.supplied()),Scope.CURRENT).activeTask()).containsExactly(example.supplied());
    }
    @ParameterizedTest @MethodSource("targetCases")
    void noOtherMetricCanBeSubstitutedWhileFillingAPendingTarget(TargetCase example) {
        var initial=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(example.pending()),Scope.CURRENT);
        var waiting=SemanticContextTransitions.waitForTarget(initial,example.slot());
        var alternatives=new java.util.ArrayList<SemanticQuery>(targetCases().map(TargetCase::supplied).toList());
        alternatives.add(new SemanticQuery.ActiveCount(true));alternatives.add(new SemanticQuery.ActiveList(true,0));
        for (var changed:alternatives) if (!changed.metric().equals(example.supplied().metric())) {
            assertThatThrownBy(() -> SemanticContextTransitions.resume(waiting,List.of(changed),Scope.UNSPECIFIED)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(waiting.activeTask()).containsExactly(example.pending());
    }
    private static Binding binding(Slot slot,int ordinal,Kind kind) {
        return new Binding(new PendingSlot(0,slot,ordinal),new Resource(kind,100+ordinal,"fixture",List.of()));
    }
    @ParameterizedTest @MethodSource("targetCases")
    void eachTargetBearingMetricRequiresAllCanonicalBindingsBeforeBecomingReady(TargetCase example) {
        var query=example.supplied();var state=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query));
        var refs=example.references();var plan=new ResolvedPlan(UUID.randomUUID(),0,query,refs,"fixture-population",AUTH);
        assertThat(SemanticContextTransitions.resolved(state,List.of(plan)).phase()).isEqualTo(Phase.READY);
        var incomplete=new ResolvedPlan(plan.id(),0,query,refs.subList(0,refs.size()-1),plan.population(),AUTH);
        assertThatThrownBy(() -> SemanticContextTransitions.resolved(state,List.of(incomplete))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void zeroTargetMetricsNeverNeedInventedResources() {
        for(var query:List.<SemanticQuery>of(new SemanticQuery.ActiveCount(true),new SemanticQuery.ActiveList(true,0))) {
            var state=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query));
            assertThat(SemanticContextTransitions.resolved(state,List.of(new ResolvedPlan(UUID.randomUUID(),0,query,List.of(),"active_students",AUTH))).phase()).isEqualTo(Phase.READY);
            assertThatThrownBy(() -> SemanticContextTransitions.waitForTarget(state,new PendingSlot(0,Slot.EXAM,0))).isInstanceOf(IllegalArgumentException.class);
            var invalidSlot=new PendingSlot(0,Slot.EXAM,0);
            var corrupt=new SemanticConversationState(2,state.contextVersion(),Phase.WAITING_FOR_TARGET,state.taskId(),state.activeTask(),List.of(),List.of(invalidSlot),null,null,List.of(),List.of(),ReferenceTask.empty(),Scope.UNSPECIFIED);
            assertThat(SemanticContextTransitions.supplyTarget(corrupt,invalidSlot,E)).isEmpty();
        }
    }
    @ParameterizedTest @ValueSource(ints={-1,1,10})
    void scalarSlotsCannotUseNonzeroOrOutOfRangeOrdinals(int ordinal) {
        var state=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.FindExam(null)));
        assertThatThrownBy(() -> SemanticContextTransitions.waitForTarget(state,new PendingSlot(0,Slot.EXAM,ordinal))).isInstanceOf(IllegalArgumentException.class);
    }
    @ParameterizedTest @MethodSource("targetCases")
    void unrelatedResourceSlotsCannotBeAddedToAnyMetric(TargetCase example) {
        var state=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(example.supplied()));
        var allowed=example.references().stream().map(ref->ref.slot().slot()).collect(java.util.stream.Collectors.toSet());
        for (var slot:Slot.values()) if (!allowed.contains(slot)) {
            assertThatThrownBy(() -> SemanticContextTransitions.waitForTarget(state,new PendingSlot(0,slot,0))).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @ParameterizedTest @MethodSource("targetCases")
    void anUnverifiedStoredPendingSlotCannotSubstituteAnotherResourceKind(TargetCase example) {
        var base=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(example.supplied()));
        var allowed=example.references().stream().map(ref->ref.slot().slot()).collect(java.util.stream.Collectors.toSet());
        for (var kind:Slot.values()) if (!allowed.contains(kind)) {
            var wrong=new PendingSlot(0,kind,0);
            var corrupt=new SemanticConversationState(2,base.contextVersion(),Phase.WAITING_FOR_TARGET,base.taskId(),base.activeTask(),List.of(),List.of(wrong),null,null,List.of(),List.of(),ReferenceTask.empty(),Scope.UNSPECIFIED);
            assertThat(SemanticContextTransitions.supplyTarget(corrupt,wrong,B)).isEmpty();
        }
    }
    @Test void planSetCannotDuplicateTasksExceedBudgetOrBindAnotherTask() {
        var query=new SemanticQuery.ClassMembers(A,0);
        var state=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query,new SemanticQuery.ClassMembers(B,0)));
        var good=new ResolvedPlan(UUID.randomUUID(),0,query,List.of(binding(Slot.CLASS,0,Kind.CLASS)),"fixture",AUTH);
        for (var plans:List.of(List.of(good,good),List.of(good,good,good),
                List.of(new ResolvedPlan(UUID.randomUUID(),-1,query,List.of(),"fixture",AUTH)),
                List.of(new ResolvedPlan(UUID.randomUUID(),2,query,List.of(),"fixture",AUTH)))) {
            assertThatThrownBy(() -> SemanticContextTransitions.resolved(state,plans)).isInstanceOf(IllegalArgumentException.class);
        }
        var wrongTask=new Binding(new PendingSlot(1,Slot.CLASS,0),new Resource(Kind.CLASS,100,"fixture",List.of()));
        var wrongKind=new Binding(new PendingSlot(0,Slot.CLASS,0),new Resource(Kind.EXAM,100,"fixture",List.of()));
        for (var ref:List.of(wrongTask,wrongKind)) assertThatThrownBy(() -> SemanticContextTransitions.resolved(state,
                List.of(new ResolvedPlan(UUID.randomUUID(),0,query,List.of(ref),"fixture",AUTH)))).isInstanceOf(IllegalArgumentException.class);
        var waiting=SemanticContextTransitions.waitForTarget(state,new PendingSlot(0,Slot.CLASS,0));
        assertThatThrownBy(() -> SemanticContextTransitions.resolved(waiting,List.of(good))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void scoreRefinementCannotChangeANonscoreTaskOrUseAnInvalidPosition() {
        var predicate=new SemanticQuery.ScorePredicate("lt",80);
        var count=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.ActiveCount(true)));
        assertThatThrownBy(() -> SemanticContextTransitions.refineScore(count,0,predicate)).isInstanceOf(IllegalArgumentException.class);
        var exam=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.ExamStatistics(E,List.of(),null)));
        for (int index:List.of(-1,1)) assertThatThrownBy(() -> SemanticContextTransitions.refineScore(exam,index,predicate)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.refineScore(exam,0,null)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void invalidTaskIndexesCannotAcquirePendingTargets() {
        var state=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.FindAssignment(null)));
        for(int index:List.of(-1,1)) assertThatThrownBy(() -> SemanticContextTransitions.waitForTarget(state,new PendingSlot(index,Slot.ASSIGNMENT,0))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void anUnchangedResumeCannotBroadenAKnownStudentClassQualifier() {
        var pending=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget(null,true,"known class"),E,1);
        var state=SemanticContextTransitions.waitForTarget(SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(pending),Scope.CURRENT),new PendingSlot(0,Slot.STUDENT,0));
        var changed=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("student",false,"another class"),E,1);
        assertThatThrownBy(() -> SemanticContextTransitions.resume(state,List.of(changed),Scope.UNSPECIFIED)).isInstanceOf(IllegalArgumentException.class);
        var correct=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("student",false,"known class"),E,1);
        assertThat(SemanticContextTransitions.resume(state,List.of(correct),Scope.UNSPECIFIED).activeTask()).containsExactly(correct);
    }
    @Test void candidateSetShapeAndResourceTypeCannotOverrideTheRequestedSlot() {
        var state=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.FindAssignment(null)));
        var slot=new PendingSlot(0,Slot.ASSIGNMENT,0);var resource=new Resource(Kind.ASSIGNMENT,1,"fixture",List.of());
        for(var choices:List.of(List.<Choice>of(),List.of(new Choice("same",resource),new Choice("same",resource)),List.of(new Choice(" ",resource)),List.of(new Choice("x".repeat(129),resource)),List.of(new Choice("wrong",new Resource(Kind.EXAM,1,"fixture",List.of()))))) {
            assertThatThrownBy(() -> SemanticContextTransitions.waitForSelection(state,3,slot,choices,Instant.now().plusSeconds(120))).isInstanceOf(IllegalArgumentException.class);
        }
        var tooMany=java.util.stream.IntStream.range(0,21).mapToObj(i->new Choice("choice-"+i,resource)).toList();
        assertThatThrownBy(() -> SemanticContextTransitions.waitForSelection(state,3,slot,tooMany,Instant.now().plusSeconds(120))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void continuationModesRejectMissingTaskChangedScopeOrChangedQuery() {
        var query=new SemanticQuery.ActiveList(true,0);
        var empty=SemanticConversationState.empty(0);
        var current=SemanticContextTransitions.begin(empty,List.of(query),Scope.CURRENT);
        assertThat(SemanticContextTransitions.repeat(current,List.of(query),Scope.CURRENT).scopeMention()).isEqualTo(Scope.CURRENT);
        assertThatThrownBy(() -> SemanticContextTransitions.repeat(empty,List.of(query),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.repeat(current,List.of(new SemanticQuery.ActiveList(true,1)),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.repeat(current,List.of(query),Scope.OTHER)).isInstanceOf(IllegalArgumentException.class);
        var unverified=new SemanticConversationState(2,current.contextVersion(),current.phase(),current.taskId(),current.activeTask(),List.of(),List.of(),null,
                new Continuation(0,1,Instant.now().plusSeconds(60)),List.of(),List.of(),ReferenceTask.empty(),Scope.CURRENT);
        assertThatThrownBy(() -> SemanticContextTransitions.exhaustedPage(unverified,List.of(query),Scope.UNSPECIFIED)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.begin(empty,List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.begin(empty,List.of(query,query,query))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void resumeCannotReplaceMissingWorkUnresolvedCandidatesOrKnownScope() {
        var query=new SemanticQuery.FindExam(null);var proposed=new SemanticQuery.FindExam(E);var slot=new PendingSlot(0,Slot.EXAM,0);
        var initial=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query),Scope.CURRENT);
        var waiting=SemanticContextTransitions.waitForTarget(initial,slot);
        assertThatThrownBy(() -> SemanticContextTransitions.resume(SemanticConversationState.empty(0),List.of(proposed),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.resume(initial,List.of(proposed),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.resume(waiting,List.of(proposed,proposed),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.resume(waiting,List.of(proposed),Scope.OTHER)).isInstanceOf(IllegalArgumentException.class);
        var selection=SemanticContextTransitions.waitForSelection(initial,3,slot,List.of(new Choice("pick",new Resource(Kind.EXAM,101,"fixture",List.of()))),Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> SemanticContextTransitions.resume(selection,List.of(proposed),Scope.UNSPECIFIED)).isInstanceOf(IllegalArgumentException.class);
        assertThat(SemanticContextTransitions.resume(waiting,List.of(query),Scope.UNSPECIFIED).pendingSlots()).containsExactly(slot);
        for(var wrong:List.<SemanticQuery>of(new SemanticQuery.ActiveCount(true),new SemanticQuery.ActiveList(true,0))) {
            assertThatThrownBy(() -> SemanticContextTransitions.resume(waiting,List.of(wrong),Scope.UNSPECIFIED)).isInstanceOf(IllegalArgumentException.class);
        }
        var chosen=SemanticContextTransitions.choose(selection,3,selection.contextVersion(),"pick",Instant.now()).orElseThrow();
        var resumed=SemanticContextTransitions.resume(chosen,List.of(query),Scope.UNSPECIFIED);
        assertThat(resumed.selectedRefs()).containsExactlyElementsOf(chosen.selectedRefs());
    }
    @Test void refinementKeepsIndependentNonscoreWorkAndRefusesUnsupportedChanges() {
        var query=new SemanticQuery.ExamStatistics(E,List.of(A),null);var refined=new SemanticQuery.ExamStatistics(E,List.of(A),new SemanticQuery.ScorePredicate("lt",80));
        var count=new SemanticQuery.ActiveCount(true);var empty=SemanticConversationState.empty(0);
        var current=SemanticContextTransitions.begin(empty,List.of(count,query),Scope.CURRENT);
        assertThat(SemanticContextTransitions.refine(current,List.of(count,refined),Scope.UNSPECIFIED).activeTask()).containsExactly(count,refined);
        assertThatThrownBy(() -> SemanticContextTransitions.refine(empty,List.of(refined),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.refine(current,List.of(refined),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.refine(current,List.of(count,refined),Scope.OTHER)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.refine(current,List.of(count,query),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
        var changedTarget=new SemanticQuery.ExamStatistics(B,List.of(A),refined.scorePredicate());
        assertThatThrownBy(() -> SemanticContextTransitions.refine(current,List.of(count,changedTarget),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void candidateLookupRejectsUnknownHandleStaleInternalVersionAndWrongStoredKind() {
        var query=new SemanticQuery.FindExam(null);var slot=new PendingSlot(0,Slot.EXAM,0);var now=Instant.now();
        var initial=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query));
        assertThat(SemanticContextTransitions.choose(initial,3,initial.contextVersion(),"pick",now)).isEmpty();
        var selected=SemanticContextTransitions.waitForSelection(initial,3,slot,List.of(new Choice("pick",new Resource(Kind.EXAM,1,"fixture",List.of()))),now.plusSeconds(60));
        assertThat(SemanticContextTransitions.choose(selected,3,selected.contextVersion(),"absent",now)).isEmpty();
        for(boolean wrongKind:List.of(false,true)) {
            var candidate=selected.candidateSet();
            var changed=new CandidateSet(candidate.id(),3,wrongKind?selected.contextVersion():selected.contextVersion()-1,slot,candidate.expiresAt(),
                    List.of(new Choice("pick",new Resource(wrongKind?Kind.STUDENT:Kind.EXAM,1,"fixture",List.of()))));
            var corrupt=new SemanticConversationState(2,selected.contextVersion(),selected.phase(),selected.taskId(),selected.activeTask(),List.of(),selected.pendingSlots(),changed,null,List.of(),List.of(),ReferenceTask.empty(),selected.scopeMention());
            assertThat(SemanticContextTransitions.choose(corrupt,3,corrupt.contextVersion(),"pick",now)).isEmpty();
        }
        assertThatThrownBy(() -> SemanticContextTransitions.waitForSelection(initial,3,slot,List.of(new Choice(null,new Resource(Kind.EXAM,1,"fixture",List.of()))),now.plusSeconds(60))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void anIndependentResolvedTaskDoesNotConsumeAnotherTasksPendingSlot() {
        var ready=new SemanticQuery.ActiveCount(true);var unresolved=new SemanticQuery.FindExam(null);
        var current=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(ready,unresolved));
        var slot=new PendingSlot(1,Slot.EXAM,0);var waiting=SemanticContextTransitions.waitForTarget(current,slot);
        var resolved=SemanticContextTransitions.resolved(waiting,List.of(new ResolvedPlan(UUID.randomUUID(),0,ready,List.of(),"active_students",AUTH)));
        assertThat(resolved.phase()).isEqualTo(Phase.WAITING_FOR_TARGET);assertThat(resolved.pendingSlots()).containsExactly(slot);
        assertThat(SemanticContextTransitions.waitForTarget(waiting,slot).pendingSlots()).containsExactly(slot);
    }
    @Test void anIncompletePlanSetWithoutPendingSlotsRemainsResolving() {
        var a=new SemanticQuery.ActiveCount(true);var b=new SemanticQuery.ActiveList(true,0);
        var current=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(a,b));
        assertThat(SemanticContextTransitions.resolved(current,List.of(new ResolvedPlan(UUID.randomUUID(),0,a,List.of(),"active_students",AUTH))).phase()).isEqualTo(Phase.RESOLVING);
    }
    @Test void emptyCompletedWorkWithATaskIdCannotBeRefinedOrRepeated() {
        var state=new SemanticConversationState(2,1,Phase.COMPLETED,UUID.randomUUID(),List.of(),List.of(),List.of(),null,null,List.of(),List.of(),ReferenceTask.empty(),Scope.CURRENT);
        assertThatThrownBy(() -> SemanticContextTransitions.repeat(state,List.of(new SemanticQuery.ActiveCount(true)),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticContextTransitions.refine(state,List.of(new SemanticQuery.ExamStatistics(E,List.of(),new SemanticQuery.ScorePredicate("lt",80))),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
    }
    static Stream<TargetCase> physicallyMissingTargets() {
        return targetCases().filter(example -> !(example.pending() instanceof SemanticQuery.DistinctStudents group)
                || example.slot().ordinal()>=group.classes().size());
    }
    @ParameterizedTest @MethodSource("physicallyMissingTargets")
    void aMissingTargetThatIsNotSupplementedStaysPending(TargetCase example) {
        var current=SemanticContextTransitions.waitForTarget(SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(example.pending()),Scope.CURRENT),example.slot());
        var resumed=SemanticContextTransitions.resume(current,List.of(example.pending()),Scope.CURRENT);
        assertThat(resumed.pendingSlots()).containsExactly(example.slot());assertThat(resumed.activeTask()).containsExactly(example.pending());
        assertThat(resumed.phase()).isEqualTo(Phase.WAITING_FOR_TARGET);
    }
    @Test void aStudentWithoutAClassQualifierCanReceiveOneButCompletedWorkCannotResume() {
        var query=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget(null,true,null),E,0);
        var current=SemanticContextTransitions.waitForTarget(SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query),Scope.CURRENT),new PendingSlot(0,Slot.STUDENT,0));
        var proposed=new SemanticQuery.StudentScores(S,E,0);
        assertThat(SemanticContextTransitions.resume(current,List.of(proposed),Scope.CURRENT).activeTask()).containsExactly(proposed);
        var finished=new SemanticConversationState(2,current.contextVersion(),Phase.COMPLETED,current.taskId(),current.activeTask(),current.selectedRefs(),current.pendingSlots(),null,null,List.of(),List.of(),ReferenceTask.empty(),Scope.CURRENT);
        assertThatThrownBy(() -> SemanticContextTransitions.resume(finished,List.of(proposed),Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void targetReplacementRemovesOnlyItsOwnOldBindingAndPendingSlot() {
        var query=new SemanticQuery.StudentScores(null,null,0);var studentSlot=new PendingSlot(0,Slot.STUDENT,0);var examSlot=new PendingSlot(0,Slot.EXAM,0);
        var base=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query));
        var oldStudent=binding(Slot.STUDENT,0,Kind.STUDENT);var exam=binding(Slot.EXAM,0,Kind.EXAM);
        var waiting=new SemanticConversationState(2,base.contextVersion(),Phase.WAITING_FOR_TARGET,base.taskId(),base.activeTask(),List.of(oldStudent,exam),List.of(studentSlot,examSlot),null,null,List.of(),List.of(),ReferenceTask.empty(),Scope.UNSPECIFIED);
        var supplied=SemanticContextTransitions.supplyTarget(waiting,studentSlot,A).orElseThrow();
        assertThat(supplied.pendingSlots()).containsExactly(examSlot);assertThat(supplied.selectedRefs()).containsExactly(exam);
        var selection=SemanticContextTransitions.waitForSelection(waiting,3,studentSlot,List.of(new Choice("new",new Resource(Kind.STUDENT,999,"fixture",List.of()))),Instant.now().plusSeconds(60));
        var chosen=SemanticContextTransitions.choose(selection,3,selection.contextVersion(),"new",Instant.now()).orElseThrow();
        assertThat(chosen.selectedRefs()).hasSize(2).contains(exam).doesNotContain(oldStudent);assertThat(chosen.pendingSlots()).containsExactly(examSlot);
    }
    @Test void aGroupSlotCannotSkipAnOrdinalEvenInUnverifiedStoredState() {
        for (var query:List.<SemanticQuery>of(new SemanticQuery.DistinctStudents(List.of(A)),new SemanticQuery.ExamStatistics(E,List.of(A),null))) {
            var slot=new PendingSlot(0,query instanceof SemanticQuery.DistinctStudents?Slot.CLASSES:Slot.CLASS_SCOPE,2);
            var base=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query));
            assertThatThrownBy(() -> SemanticContextTransitions.waitForTarget(base,slot)).isInstanceOf(IllegalArgumentException.class);
            var corrupt=new SemanticConversationState(2,base.contextVersion(),Phase.WAITING_FOR_TARGET,base.taskId(),base.activeTask(),List.of(),List.of(slot),null,null,List.of(),List.of(),ReferenceTask.empty(),Scope.UNSPECIFIED);
            assertThat(SemanticContextTransitions.supplyTarget(corrupt,slot,B)).isEmpty();
        }
    }
    @Test void aStoredStudentSlotOnANonstudentMetricIsRejectedThroughPublicResume() {
        var query=new SemanticQuery.ActiveCount(true);var slot=new PendingSlot(0,Slot.STUDENT,0);
        var base=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query));
        var corrupt=new SemanticConversationState(2,base.contextVersion(),Phase.WAITING_FOR_TARGET,base.taskId(),base.activeTask(),List.of(),List.of(slot),null,null,List.of(),List.of(),ReferenceTask.empty(),Scope.UNSPECIFIED);
        assertThatThrownBy(() -> SemanticContextTransitions.resume(corrupt,List.of(new SemanticQuery.FindStudent(S)),Scope.UNSPECIFIED)).isInstanceOf(IllegalArgumentException.class);
        assertThat(corrupt.activeTask()).containsExactly(query);
    }
}
