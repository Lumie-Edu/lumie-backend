package com.lumie.ai.application.service;

import static com.lumie.ai.application.service.SemanticContextTransitions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticPendingField;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SemanticContextTransitionsTest {
    private final Instant now = Instant.parse("2026-11-26T00:00:00Z");
    private final PendingSlot examSlot = new PendingSlot(0,Slot.EXAM,0);
    private final PendingSlot studentSlot = new PendingSlot(0,Slot.STUDENT,0);
    private final Resource student = new Resource(Kind.STUDENT,42,"가상 학생",List.of("가상 B반"));

    @Test void bareExamNameFillsPendingSlotWithoutChangingMetricOrConditions() {
        var query = new SemanticQuery.ExamStatistics(null,List.of(new SemanticQuery.Target("가상 A반",false)),new SemanticQuery.ScorePredicate("lt",80));
        var pending = waitForTarget(begin(SemanticConversationState.empty(0),List.of(query)),examSlot);
        var resumed = supplyTarget(pending,examSlot,new SemanticQuery.Target("새 시험",false)).orElseThrow();
        var actual = (SemanticQuery.ExamStatistics)resumed.activeTask().getFirst();
        assertThat(actual.metric()).isEqualTo("exams.statistics");
        assertThat(actual.exam().name()).isEqualTo("새 시험");
        assertThat(actual.classScope()).isEqualTo(query.classScope());
        assertThat(actual.scorePredicate()).isEqualTo(query.scorePredicate());
        assertThat(resumed.pendingSlots()).isEmpty();
    }

    @Test void pendingGradeScoreResumePreservesTheAuthorizedExamAndRule() {
        var target=new SemanticQuery.Target("E2",false);
        var rule=SemanticQuery.GradingType.RELATIVE;
        var incomplete=new SemanticQuery.ExamGradeProjection(target,rule,9,null,null);
        var binding=new Binding(examSlot,new Resource(Kind.EXAM,42,"E2",List.of()));
        var pending=waitForCondition(SemanticConversationState.empty(0),incomplete,List.of(binding),Scope.CURRENT,SemanticPendingField.SCORE);
        assertThat(pending.phase()).isEqualTo(Phase.WAITING_FOR_CONSTRAINT);
        assertThat(pending.plans()).isEmpty();
        var complete=new SemanticQuery.ExamGradeProjection(target,rule,9,90,null);
        var resumed=resume(pending,List.of(complete),Scope.CURRENT);
        assertThat(resumed.activeTask()).containsExactly(complete);
        assertThat(resumed.selectedRefs()).containsExactly(binding);
        assertThat(resumed.taskId()).isEqualTo(pending.taskId());
        assertThat(resumed.phase()).isEqualTo(Phase.RESOLVING);
        var differentExam=new SemanticQuery.ExamGradeProjection(new SemanticQuery.Target("E3",false),rule,9,90,null);
        var differentRule=new SemanticQuery.ExamGradeProjection(target,rule,5,90,null);
        for (var invalid:List.of(incomplete,differentExam,differentRule)) {
            assertThatThrownBy(() -> resume(pending,List.of(invalid),Scope.CURRENT))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> resume(pending,List.of(complete),Scope.OTHER))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void maximumAndGradeScaleFollowUpsCannotOverwriteTheOriginalScoreOrExam() {
        var namedExam = new SemanticQuery.Target("기말고사", false);
        var boundExam = new Binding(examSlot, new Resource(Kind.EXAM, 42L, "기말고사", List.of()));
        var incomplete = new SemanticQuery.ExamGradeProjection(namedExam, SemanticQuery.GradingType.ABSOLUTE, 5, 80, null);
        var waiting = waitForCondition(SemanticConversationState.empty(0), incomplete, List.of(boundExam),
                Scope.CURRENT, SemanticPendingField.MAX_SCORE);
        var satisfied = new SemanticQuery.ExamGradeProjection(namedExam, SemanticQuery.GradingType.ABSOLUTE, 5, 80, 100);
        assertThat(resume(waiting, List.of(satisfied), Scope.UNSPECIFIED).activeTask()).containsExactly(satisfied);
        assertThat(resume(waiting, List.of(satisfied), Scope.UNSPECIFIED).selectedRefs()).containsExactly(boundExam);
        assertThatThrownBy(() -> resume(waiting, List.of(new SemanticQuery.ExamGradeProjection(
                namedExam, SemanticQuery.GradingType.ABSOLUTE, 5, 90, 100)), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);

        var unknownScale = new SemanticQuery.ExamGradeProjection(namedExam, SemanticQuery.GradingType.RELATIVE, null, 90, 100);
        var scale = waitForCondition(SemanticConversationState.empty(0), unknownScale, List.of(boundExam),
                Scope.CURRENT, SemanticPendingField.SCALE);
        var nine = new SemanticQuery.ExamGradeProjection(namedExam, SemanticQuery.GradingType.RELATIVE, 9, 90, 100);
        assertThat(resume(scale, List.of(nine), Scope.CURRENT).activeTask()).containsExactly(nine);
        assertThatThrownBy(() -> resume(scale, List.of(new SemanticQuery.ExamGradeProjection(
                namedExam, SemanticQuery.GradingType.ABSOLUTE, 9, 90, 100)), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);

        var contextOnly = new SemanticQuery.ExamGradeProjection(new SemanticQuery.Target(null, true),
                SemanticQuery.GradingType.RELATIVE, null, 90, 100);
        assertThatThrownBy(() -> waitForCondition(SemanticConversationState.empty(0), contextOnly,
                List.of(boundExam), Scope.CURRENT, SemanticPendingField.SCALE)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void pendingStatisticsConditionCannotChangeTheAuthorizedCohort() {
        var exam=new SemanticQuery.Target("E1",false);
        var group=new SemanticQuery.Target("A반",false);
        var query=new SemanticQuery.ExamStatistics(exam,List.of(group),null);
        var examBinding=new Binding(examSlot,new Resource(Kind.EXAM,42,"E1",List.of()));
        var classBinding=new Binding(new PendingSlot(0,Slot.CLASS_SCOPE,0),
                new Resource(Kind.CLASS,43,"A반",List.of()));
        var bindings=List.of(examBinding,classBinding);
        var pending=waitForCondition(SemanticConversationState.empty(0),query,bindings,Scope.CURRENT,
                SemanticPendingField.SCORE_PREDICATE);
        var condition=new SemanticQuery.ScorePredicate("lt",80);
        var exact=new SemanticQuery.ExamStatistics(exam,List.of(group),condition);
        assertThat(resume(pending,List.of(exact),Scope.CURRENT).selectedRefs()).isEqualTo(bindings);
        var expanded=new SemanticQuery.ExamStatistics(exam,List.of(),condition);
        assertThatThrownBy(() -> resume(pending,List.of(expanded),Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> waitForCondition(SemanticConversationState.empty(0),query,List.of(examBinding),
                Scope.CURRENT,SemanticPendingField.SCORE_PREDICATE)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void anEmptyUnionRequiresDistinctNamedClassesBeforeResume() {
        var groupSlot=new PendingSlot(0,Slot.CLASSES,0);
        var empty=new SemanticQuery.DistinctStudents(List.of());
        var pending=waitForTarget(begin(SemanticConversationState.empty(0),List.of(empty),Scope.CURRENT),groupSlot);
        var a=new SemanticQuery.Target("A반",false);
        var b=new SemanticQuery.Target("B반",false);
        var all=new SemanticQuery.DistinctStudents(List.of(a,b));
        var resumed=resume(pending,List.of(all),Scope.CURRENT);
        assertThat(resumed.taskId()).isEqualTo(pending.taskId());
        assertThat(resumed.activeTask()).containsExactly(all);
        assertThat(resumed.pendingSlots()).isEmpty();
        for (var wrong:List.of(List.of(a),List.of(a,a),List.of(a,new SemanticQuery.Target(null,true)))) {
            assertThatThrownBy(() -> resume(pending,List.of(new SemanticQuery.DistinctStudents(wrong)),Scope.CURRENT))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void unansweredAgeResumeKeepsTheRequestedCountProjection() {
        var before=new SemanticQuery.QnaUnanswered(null,true);
        var pending=waitForCondition(SemanticConversationState.empty(0),before,List.of(),Scope.CURRENT,
                SemanticPendingField.MIN_AGE_HOURS);
        var after=new SemanticQuery.QnaUnanswered(24,true);
        assertThat(resume(pending,List.of(after),Scope.CURRENT).activeTask()).containsExactly(after);
        assertThatThrownBy(() -> resume(pending,List.of(new SemanticQuery.QnaUnanswered(24,false)),Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(pending,List.of(new SemanticQuery.QnaSummary(null)),Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void staffScopeConfirmationCanOnlyResumeTheSavedActiveCount() {
        var query=new SemanticQuery.ActiveStaffCount(true);
        var pending=waitForCondition(SemanticConversationState.empty(0),query,List.of(),Scope.CURRENT,
                SemanticPendingField.ACTIVE_STAFF_ONLY);
        assertThat(pending.plans()).isEmpty();
        assertThat(resume(pending,List.of(query),Scope.CURRENT).activeTask()).containsExactly(query);
        assertThatThrownBy(() -> resume(pending,List.of(new SemanticQuery.ActiveCount(true)),Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(pending,List.of(query),Scope.OTHER))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void selectingPendingTenantDetailCannotChangeScopeOrStartAWrite() {
        var identity=new SemanticQuery.CurrentTenantIdentity();
        var pending=waitForCondition(SemanticConversationState.empty(0),identity,List.of(),Scope.CURRENT,
                SemanticPendingField.TENANT_READ_DETAIL);
        var logo=new SemanticQuery.CurrentTenantBranding(SemanticQuery.BrandingProjection.LOGO);
        assertThat(resume(pending,List.of(logo),Scope.CURRENT).activeTask()).containsExactly(logo);
        assertThatThrownBy(() -> resume(pending,List.of(logo),Scope.OTHER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(pending,List.of(new SemanticQuery.TenantRenameGuard()),Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void ownAccountClarificationRequiresOneSupportedFieldInTheOriginalScope() {
        var query=new SemanticQuery.CurrentAccountDetails(null);
        var pending=waitForCondition(SemanticConversationState.empty(0),query,List.of(),Scope.CURRENT,
                SemanticPendingField.AUTH_READ_DETAIL);
        var name=new SemanticQuery.CurrentAccountDetails(SemanticQuery.AccountProjection.DISPLAY_NAME);
        assertThat(resume(pending,List.of(name),Scope.CURRENT).activeTask()).containsExactly(name);
        assertThatThrownBy(() -> resume(pending,List.of(query),Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(pending,List.of(name),Scope.OTHER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(pending,List.of(new SemanticQuery.CurrentTenantIdentity()),Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void assignmentClarificationFillsOnlyTheRequestedInputAndKeepsTaskIdentity() {
        var operation=SemanticQuery.AssignmentAtomicOperation.SUBMISSION_SCORE;
        var initial=new SemanticQuery.AssignmentAtomicRead(operation,null,null,null);
        var waiting=waitForCondition(SemanticConversationState.empty(0),initial,List.of(),Scope.CURRENT,
                SemanticPendingField.ASSIGNMENT_REF);
        var partial=new SemanticQuery.AssignmentAtomicRead(operation,"917001",null,null);
        assertThatThrownBy(() -> resume(waiting,List.of(partial),Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        var studentPending=waitForCondition(waiting,partial,List.of(),Scope.CURRENT,SemanticPendingField.ASSIGNMENT_STUDENT_REF);
        assertThat(studentPending.taskId()).isEqualTo(waiting.taskId());
        var correct=new SemanticQuery.AssignmentAtomicRead(operation,"917001","911601",null);
        assertThat(resume(studentPending,List.of(correct),Scope.CURRENT).activeTask()).containsExactly(correct);
        var differentAssignment=new SemanticQuery.AssignmentAtomicRead(operation,"917003","911601",null);
        assertThatThrownBy(() -> resume(studentPending,List.of(differentAssignment),Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(studentPending,List.of(correct),Scope.OTHER))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void compositeAssignmentClarificationKeepsTheOriginalOperands() {
        var empty = SemanticConversationState.empty(0);
        var eligibility = new SemanticQuery.AssignmentRecipientEligibility(null, "S5", "A반");
        var waiting = waitForCondition(empty, eligibility, List.of(), Scope.CURRENT,
                SemanticPendingField.ASSIGNMENT_NAME);
        var complete = new SemanticQuery.AssignmentRecipientEligibility("A1", "S5", "A반");
        var resumed = resume(waiting, List.of(complete), Scope.CURRENT);
        assertThat(resumed.taskId()).isEqualTo(waiting.taskId());
        assertThat(resumed.activeTask()).containsExactly(complete);
        assertThatThrownBy(() -> resume(waiting, List.of(
                new SemanticQuery.AssignmentRecipientEligibility("A1", "S6", "A반")), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(waiting, List.of(
                new SemanticQuery.AssignmentRecipientEligibility("A1", "S5", "B반")), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(waiting, List.of(complete), Scope.OTHER))
                .isInstanceOf(IllegalArgumentException.class);

        var history = new SemanticQuery.AssignmentUnsubmittedHistory("A3", null);
        var waitingForTime = waitForCondition(empty, history, List.of(), Scope.CURRENT,
                SemanticPendingField.ASSIGNMENT_AS_OF);
        var instant = java.time.Instant.parse("2026-11-20T03:00:00Z");
        var historical = new SemanticQuery.AssignmentUnsubmittedHistory("A3", instant);
        assertThat(resume(waitingForTime, List.of(historical), Scope.CURRENT).activeTask())
                .containsExactly(historical);
        assertThatThrownBy(() -> resume(waitingForTime, List.of(
                new SemanticQuery.AssignmentUnsubmittedHistory("A1", instant)), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void studentScoreClassReplyCannotReplaceTheStudentOrExam() {
        var exam = new SemanticQuery.Target("기말고사", false);
        var query = new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("박가을", false, null), exam, 0);
        var pending = waitForTarget(begin(SemanticConversationState.empty(0), List.of(query)),
                new PendingSlot(0, Slot.STUDENT, 0));
        var qualified = new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("박가을", false, "심화2반"), exam, 0);
        var resumed = resume(pending, List.of(qualified), Scope.UNSPECIFIED);
        assertThat(resumed.taskId()).isEqualTo(pending.taskId());
        assertThat(resumed.activeTask()).containsExactly(qualified);

        var otherStudent = new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("박여름", false, "심화2반"), exam, 0);
        assertThatThrownBy(() -> resume(pending, List.of(otherStudent), Scope.UNSPECIFIED))
                .isInstanceOf(IllegalArgumentException.class);
        var otherExam = new SemanticQuery.StudentScores(qualified.student(), new SemanticQuery.Target("중간고사", false), 0);
        assertThatThrownBy(() -> resume(pending, List.of(otherExam), Scope.UNSPECIFIED))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void reminderDraftKeepsDayAndTimeAndOnlyACompletePreviewCanResume() {
        var draft=new SemanticQuery.ScheduleInputDraft(4,null,null,null);
        var waiting=waitForCondition(SemanticConversationState.empty(0),draft,List.of(),Scope.CURRENT,
                SemanticPendingField.SCHEDULE_TIME);
        var suppliedTime=new SemanticQuery.ScheduleInputDraft(4,15,20,null);
        var awaitingText=waitForCondition(waiting,suppliedTime,List.of(),Scope.CURRENT,SemanticPendingField.SCHEDULE_TEXT);
        assertThat(awaitingText.taskId()).isEqualTo(waiting.taskId());
        assertThat(awaitingText.plans()).isEmpty();
        var preview=new SemanticQuery.SchedulePreview(4,15,20,"교실 준비 확인");
        assertThat(resume(awaitingText,List.of(preview),Scope.CURRENT).activeTask()).containsExactly(preview);
        var wrong=new SemanticQuery.SchedulePreview(2,15,20,"교실 준비 확인");
        assertThatThrownBy(() -> resume(awaitingText,List.of(wrong),Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(awaitingText,List.of(preview),Scope.OTHER))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void scoreRefinementPreservesExamAndClassCohort() {
        var query = new SemanticQuery.ExamStatistics(new SemanticQuery.Target("이전 시험",false),List.of(new SemanticQuery.Target("가상 A반",false)),null);
        var state = begin(SemanticConversationState.empty(0),List.of(query));
        var refined = refineScore(state,0,new SemanticQuery.ScorePredicate("lt",80));
        var actual = (SemanticQuery.ExamStatistics)refined.activeTask().getFirst();
        assertThat(actual.exam()).isEqualTo(query.exam());
        assertThat(actual.classScope()).isEqualTo(query.classScope());
        assertThat(actual.scorePredicate().value()).isEqualTo(80);
    }

    @Test void explicitNewTaskDropsPreviousPredicateAndCandidates() {
        var previous = begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.StudentScores(null,null,0)));
        previous = waitForSelection(previous,10,studentSlot,List.of(new Choice("old-choice",student)),now.plusSeconds(60));
        var current = begin(previous,List.of(new SemanticQuery.ExamStatistics(new SemanticQuery.Target("새 시험",false),List.of(),null)));
        assertThat(current.candidateSet()).isNull();
        assertThat(current.selectedRefs()).isEmpty();
        assertThat(((SemanticQuery.ExamStatistics)current.activeTask().getFirst()).scorePredicate()).isNull();
        assertThat(choose(current,10,current.contextVersion(),"old-choice",now)).isEmpty();
    }

    @Test void candidateChoiceCannotCrossConversationOrContextVersionOrExpiry() {
        var state = begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.StudentScores(null,null,0)));
        state = waitForSelection(state,10,studentSlot,List.of(new Choice("opaque-choice",student)),now.plusSeconds(60));
        assertThat(choose(state,11,state.contextVersion(),"opaque-choice",now)).isEmpty();
        assertThat(choose(state,10,state.contextVersion()-1,"opaque-choice",now)).isEmpty();
        assertThat(choose(state,10,state.contextVersion(),"opaque-choice",now.plusSeconds(60))).isEmpty();
        assertThat(choose(state,10,state.contextVersion(),"invented",now)).isEmpty();
    }

    @Test void validSelectionBindsOnlyStudentSlotAndIsConsumedOnce() {
        var state = waitForTarget(begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.StudentScores(null,null,0))),examSlot);
        state = waitForSelection(state,10,studentSlot,List.of(new Choice("opaque-choice",student)),now.plusSeconds(60));
        var chosen = choose(state,10,state.contextVersion(),"opaque-choice",now).orElseThrow();
        assertThat(chosen.activeTask().getFirst().metric()).isEqualTo("students.exam_scores");
        assertThat(chosen.selectedRefs()).containsExactly(new Binding(studentSlot,student));
        assertThat(chosen.pendingSlots()).containsExactly(examSlot);
        assertThat(chosen.candidateSet()).isNull();
        assertThat(choose(chosen,10,chosen.contextVersion(),"opaque-choice",now)).isEmpty();
    }

    @Test void unrequestedTargetSlotCannotChangeTask() {
        var state = waitForTarget(begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.ExamStatistics(null,List.of(),null))),examSlot);
        assertThat(supplyTarget(state,studentSlot,new SemanticQuery.Target("학생",false))).isEmpty();
    }

    @Test void freshConversationDoesNotInheritAnyOtherConversation() {
        var occupied = waitForTarget(begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.ExamStatistics(null,List.of(),null))),examSlot);
        var fresh = SemanticConversationState.empty(0);
        assertThat(fresh.activeTask()).isEmpty();
        assertThat(fresh.pendingSlots()).isEmpty();
        assertThat(fresh.selectedRefs()).isEmpty();
        assertThat(occupied.pendingSlots()).hasSize(1);
    }

    @Test void stateSnapshotsCannotBeMutatedByACaller() {
        var state = begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.ActiveCount(true)));
        assertThatThrownBy(() -> state.activeTask().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void candidateResourceKindMustMatchTheRequestedSlot() {
        var state = begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.ExamStatistics(null,List.of(),null)));
        assertThatThrownBy(() -> waitForSelection(state,10,examSlot,List.of(new Choice("student-as-exam",student)),now.plusSeconds(60)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void countTaskCannotAcquireAnExamSlot() {
        var state = begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.ActiveCount(true)));
        assertThatThrownBy(() -> waitForTarget(state,examSlot)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void refinementCannotRemoveAnExistingScoreCondition() {
        var state = begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.ExamStatistics(new SemanticQuery.Target("시험",false),List.of(),new SemanticQuery.ScorePredicate("lt",80))));
        assertThatThrownBy(() -> refineScore(state,0,null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void resolvedPlanCannotReplaceTheRequestedMetric() {
        var state = begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.ActiveCount(true)));
        var substitute = new ResolvedPlan(UUID.randomUUID(),0,new SemanticQuery.ActiveList(true,0),List.of(),"active_students",new AuthorizationStamp(1,2,"OWNER",List.of()));
        assertThatThrownBy(() -> resolved(state,List.of(substitute))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void resolvedPlanCannotOmitAnOriginalCondition() {
        var query = new SemanticQuery.ExamStatistics(new SemanticQuery.Target("시험",false),List.of(new SemanticQuery.Target("가상 A반",false)),new SemanticQuery.ScorePredicate("lt",80));
        var state = begin(SemanticConversationState.empty(0),List.of(query));
        var substitute = new ResolvedPlan(UUID.randomUUID(),0,new SemanticQuery.ExamStatistics(query.exam(),List.of(),null),List.of(),"exam_results",new AuthorizationStamp(1,2,"OWNER",List.of()));
        assertThatThrownBy(() -> resolved(state,List.of(substitute))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void onlyMatchingPreparedPlanBecomesReady() {
        var query = new SemanticQuery.ActiveCount(true);
        var state = begin(SemanticConversationState.empty(0),List.of(query));
        var plan = new ResolvedPlan(UUID.randomUUID(),0,query,List.of(),"active_students",new AuthorizationStamp(1,2,"OWNER",List.of()));
        var ready = resolved(state,List.of(plan));
        assertThat(ready.phase()).isEqualTo(Phase.READY);
        assertThat(ready.plans()).containsExactly(plan);
        assertThat(ready.contextVersion()).isGreaterThan(state.contextVersion());
    }

    @Test void examPlanNeedsAnAuthoritativelyResolvedExam() {
        var query = new SemanticQuery.ExamStatistics(new SemanticQuery.Target("시험",false),List.of(),null);
        var state = begin(SemanticConversationState.empty(0),List.of(query));
        var unresolved = new ResolvedPlan(UUID.randomUUID(),0,query,List.of(),"exam_results",new AuthorizationStamp(1,2,"OWNER",List.of()));
        assertThatThrownBy(() -> resolved(state,List.of(unresolved))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resolvingOneOfTwoTasksKeepsTheOtherTaskPending() {
        var count = new SemanticQuery.ActiveCount(true);
        var exam = new SemanticQuery.FindExam(null);
        var slot = new PendingSlot(1, Slot.EXAM, 0);
        var state = begin(SemanticConversationState.empty(0), List.of(count, exam), Scope.CURRENT);
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, count, List.of(), "active_students",
                new AuthorizationStamp(7, 41, "OWNER", List.of()));
        assertThat(resolved(state, List.of(plan)).phase()).isEqualTo(Phase.RESOLVING);
        var pending = waitForTarget(state, slot);
        var partial = resolved(pending, List.of(plan));
        assertThat(partial.phase()).isEqualTo(Phase.WAITING_FOR_TARGET);
        assertThat(partial.pendingSlots()).containsExactly(slot);
        assertThat(partial.plans()).containsExactly(plan);
        assertThatThrownBy(() -> resume(partial, List.of(exam), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        var named = new SemanticQuery.FindExam(new SemanticQuery.Target("기말고사", false));
        assertThatThrownBy(() -> resume(partial, List.of(count, named), Scope.OTHER))
                .isInstanceOf(IllegalArgumentException.class);
        var resumed = resume(partial, List.of(count, named), Scope.CURRENT);
        assertThat(resumed.activeTask()).containsExactly(count, named);
        assertThat(resumed.taskId()).isEqualTo(partial.taskId());
        assertThat(resumed.pendingSlots()).isEmpty();
    }

    @Test
    void resolvingAnotherTaskRefreshesCandidateVersionAndPreservesItsScope() {
        var count = new SemanticQuery.ActiveCount(true);
        var named = new SemanticQuery.FindExam(new SemanticQuery.Target("기말고사", false));
        var state = begin(SemanticConversationState.empty(0), List.of(named, count), Scope.CURRENT);
        var exam = new Resource(Kind.EXAM, 92L, "기말고사", List.of());
        var choice = new Choice("first-exam", exam);
        var ambiguous = waitForSelection(state, 10L, examSlot, List.of(choice), now.plusSeconds(60));
        var plan = new ResolvedPlan(UUID.randomUUID(), 1, count, List.of(), "active_students",
                new AuthorizationStamp(7, 41, "OWNER", List.of()));
        var updated = resolved(ambiguous, List.of(plan));
        assertThat(updated.phase()).isEqualTo(Phase.WAITING_FOR_SELECTION);
        assertThat(updated.candidateSet().id()).isEqualTo(ambiguous.candidateSet().id());
        assertThat(choose(updated, 10L, ambiguous.contextVersion(), choice.handle(), now)).isEmpty();
        assertThat(choose(updated, 10L, updated.contextVersion(), "invalid", now)).isEmpty();
        var selected = choose(updated, 10L, updated.contextVersion(), choice.handle(), now).orElseThrow();
        assertThat(selected.selectedRefs()).containsExactly(new Binding(examSlot, exam));
        assertThat(selected.scopeMention()).isEqualTo(Scope.CURRENT);
    }

    @Test
    void rejectsRepeatedPlansOrBindingsThatBelongToAnotherTask() {
        var exam = new SemanticQuery.FindExam(new SemanticQuery.Target("기말고사", false));
        var state = begin(SemanticConversationState.empty(0), List.of(exam, exam), Scope.CURRENT);
        var otherSlot = new PendingSlot(1, Slot.EXAM, 0);
        var resource = new Resource(Kind.EXAM, 92L, "기말고사", List.of());
        var wrongPlan = new ResolvedPlan(UUID.randomUUID(), 0, exam, List.of(new Binding(otherSlot, resource)),
                "official_exam", new AuthorizationStamp(7, 41, "OWNER", List.of()));
        assertThatThrownBy(() -> resolved(state, List.of(wrongPlan, wrongPlan)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolved(state, List.of(wrongPlan)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolved(state, List.of(wrongPlan, wrongPlan, wrongPlan)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exhaustedPageCannotAuthorizeReadsForAnotherTaskOrWhileAContinuationExists() {
        var query = new SemanticQuery.ActiveList(true, 0);
        var state = begin(SemanticConversationState.empty(0), List.of(query), Scope.CURRENT);
        var exhausted = exhaustedPage(state, List.of(query), Scope.UNSPECIFIED);
        assertThat(exhausted.taskId()).isEqualTo(state.taskId());
        assertThat(exhausted.activeTask()).containsExactly(query);
        assertThatThrownBy(() -> exhaustedPage(state, List.of(new SemanticQuery.ActiveList(true, 1)), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repeat(state, List.of(query), Scope.OTHER))
                .isInstanceOf(IllegalArgumentException.class);
        var paginated = new SemanticConversationState(2, state.contextVersion(), Phase.COMPLETED, state.taskId(),
                List.of(query), List.of(), List.of(), null, new Continuation(0, 1, now.plusSeconds(60)),
                List.of(), List.of(), ReferenceTask.empty(), Scope.CURRENT);
        assertThatThrownBy(() -> exhaustedPage(paginated, List.of(query), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private SemanticConversationState resolvedContextClassGroup() {
        var query=new SemanticQuery.DistinctStudents(List.of(new SemanticQuery.Target(null,true)));
        var state=begin(SemanticConversationState.empty(0),List.of(query));
        var slot=new PendingSlot(0,Slot.CLASSES,0);
        var resources=List.of(new Binding(slot,new Resource(Kind.CLASS,301,"A반",List.of())),new Binding(slot,new Resource(Kind.CLASS,302,"B반",List.of())));
        var plan=new ResolvedPlan(UUID.randomUUID(),0,query,resources,"class_union",new AuthorizationStamp(7,41,"OWNER",List.of()));
        return resolved(state,List.of(plan));
    }
    @Test void confirmedContextGroupKeepsAllResourcesInOneSemanticSlotWhenRepeated() {
        var state=resolvedContextClassGroup();
        var repeated=repeat(state,state.activeTask(),com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope.UNSPECIFIED);
        var found=new SemanticReferenceResolver().resolve(new SemanticQuery.Target(null,true),new PendingSlot(0,Slot.CLASSES,0),Kind.CLASS,true,repeated,
                name -> { throw new AssertionError("Context group must not be re-searched by name"); },java.util.Optional::of);
        assertThat(found.resources().stream().map(Resource::id)).containsExactly(301L,302L);
    }
    @Test void nextTaskSnapshotKeepsTheWholeGroupInsteadOfOverwritingTheSameSlot() {
        var state=resolvedContextClassGroup();
        var next=begin(state,state.activeTask());
        assertThat(next.referenceTask().bindings().stream().map(binding -> binding.resource().id())).containsExactly(301L,302L);
    }

    @Test
    void aPendingClassQualifierKeepsTheOriginalExamAndThreshold() {
        var exam = new SemanticQuery.Target("기말고사", false);
        var criterion = new SemanticQuery.ScorePredicate("lt", 80);
        var classSlot = new PendingSlot(0, Slot.CLASS_SCOPE, 0);
        var initial = new SemanticQuery.ExamStatistics(exam, List.of(), criterion);
        var pending = waitForTarget(begin(SemanticConversationState.empty(0), List.of(initial), Scope.CURRENT), classSlot);
        assertThat(resume(pending, List.of(initial), Scope.CURRENT).pendingSlots()).containsExactly(classSlot);

        var selected = new SemanticQuery.Target("A반", false);
        var exact = new SemanticQuery.ExamStatistics(exam, List.of(selected), criterion);
        var resumed = resume(pending, List.of(exact), Scope.CURRENT);
        assertThat(resumed.activeTask()).containsExactly(exact);
        assertThat(resumed.taskId()).isEqualTo(pending.taskId());
        assertThatThrownBy(() -> resume(pending, List.of(new SemanticQuery.ExamStatistics(
                new SemanticQuery.Target("중간고사", false), List.of(selected), criterion)), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(pending, List.of(new SemanticQuery.ExamStatistics(
                exam, List.of(selected), new SemanticQuery.ScorePredicate("lt", 90))), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aClassUnionCanResolveASecondTargetWithoutReplacingItsFirstClass() {
        var a = new SemanticQuery.Target("A반", false);
        var unresolved = new SemanticQuery.Target(null, true);
        var b = new SemanticQuery.Target("B반", false);
        var c = new SemanticQuery.Target("C반", false);
        var secondClass = new PendingSlot(0, Slot.CLASSES, 1);
        var initial = new SemanticQuery.DistinctStudents(List.of(a, unresolved));
        var pending = waitForTarget(begin(SemanticConversationState.empty(0), List.of(initial), Scope.CURRENT), secondClass);
        var valid = new SemanticQuery.DistinctStudents(List.of(a, b));
        var resumed = resume(pending, List.of(valid), Scope.CURRENT);
        assertThat(resumed.activeTask()).containsExactly(valid);
        assertThat(resumed.pendingSlots()).isEmpty();
        assertThatThrownBy(() -> resume(pending, List.of(new SemanticQuery.DistinctStudents(List.of(c, b))), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(pending, List.of(new SemanticQuery.DistinctStudents(List.of(a))), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMissingAssignmentNameKeepsTheStudentAndTheOtherRequestedField() {
        var query = new SemanticQuery.AssignmentScoreComparison(null, "가상 학생");
        var scope = Scope.CURRENT;
        var current = SemanticConversationState.empty(0);
        var pending = waitForCondition(current, query, List.of(), scope, SemanticPendingField.ASSIGNMENT_NAME);
        var supplied = new SemanticQuery.AssignmentScoreComparison("독해", "가상 학생");
        assertThat(resume(pending, List.of(supplied), scope).activeTask()).containsExactly(supplied);
        assertThatThrownBy(() -> resume(pending, List.of(new SemanticQuery.AssignmentScoreComparison("독해", "다른 학생")), scope))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> waitForCondition(current, new SemanticQuery.AssignmentScoreComparison(null, null),
                List.of(), scope, SemanticPendingField.ASSIGNMENT_NAME)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> waitForCondition(current, new SemanticQuery.AssignmentRecipientEligibility(null, "가상 학생", null),
                List.of(), scope, SemanticPendingField.ASSIGNMENT_NAME)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> waitForCondition(current, new SemanticQuery.AssignmentUnsubmittedHistory(null, null),
                List.of(), scope, SemanticPendingField.ASSIGNMENT_AS_OF)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aHistoricalAssignmentReadOnlyAcceptsATimeForTheSameAssignment() {
        var operation = SemanticQuery.AssignmentAtomicOperation.HISTORICAL_UNSUBMITTED;
        var query = new SemanticQuery.AssignmentAtomicRead(operation, "19", null, null);
        var pending = waitForCondition(SemanticConversationState.empty(0), query, List.of(), Scope.CURRENT,
                SemanticPendingField.ASSIGNMENT_AS_OF);
        var time = Instant.parse("2026-11-22T09:00:00Z");
        var supplied = new SemanticQuery.AssignmentAtomicRead(operation, "19", null, time);
        assertThat(resume(pending, List.of(supplied), Scope.CURRENT).activeTask()).containsExactly(supplied);
        assertThatThrownBy(() -> resume(pending, List.of(new SemanticQuery.AssignmentAtomicRead(operation, "21", null, time)), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pendingThresholdCannotBeAttachedToDuplicateMismatchedOrUnresolvedBindings() {
        var exam = new SemanticQuery.Target("기말고사", false);
        var classScope = new SemanticQuery.Target("A반", false);
        var classSlot = new PendingSlot(0, Slot.CLASS_SCOPE, 0);
        var query = new SemanticQuery.ExamStatistics(exam, List.of(classScope), null);
        var examResource = new Resource(Kind.EXAM, 41L, "기말고사", List.of());
        var classResource = new Resource(Kind.CLASS, 51L, "A반", List.of());
        var current = SemanticConversationState.empty(0);
        var correct = List.of(new Binding(examSlot, examResource), new Binding(classSlot, classResource));
        assertThat(waitForCondition(current, query, correct, Scope.CURRENT, SemanticPendingField.SCORE_PREDICATE)
                .selectedRefs()).containsExactlyElementsOf(correct);
        for (var invalid : List.of(
                List.of(new Binding(examSlot, examResource), new Binding(examSlot, examResource)),
                List.of(new Binding(examSlot, examResource), new Binding(classSlot, examResource)),
                List.of(new Binding(examSlot, examResource), new Binding(studentSlot, classResource)))) {
            assertThatThrownBy(() -> waitForCondition(current, query, invalid, Scope.CURRENT, SemanticPendingField.SCORE_PREDICATE))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (var unnamed : List.of(new SemanticQuery.ExamStatistics(null, List.of(classScope), null),
                new SemanticQuery.ExamStatistics(exam, List.of(new SemanticQuery.Target(null, true)), null))) {
            assertThatThrownBy(() -> waitForCondition(current, unnamed, correct, Scope.CURRENT, SemanticPendingField.SCORE_PREDICATE))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aMissingReminderDayCannotAlterTheAlreadyEnteredTimeOrText() {
        var before = new SemanticQuery.ScheduleInputDraft(null, 9, 30, "수업 준비");
        var current = waitForCondition(SemanticConversationState.empty(0), before, List.of(), Scope.CURRENT,
                SemanticPendingField.SCHEDULE_DAY);
        var correct = new SemanticQuery.SchedulePreview(3, 9, 30, "수업 준비");
        assertThat(resume(current, List.of(correct), Scope.UNSPECIFIED).activeTask()).containsExactly(correct);
        var replacement = new SemanticQuery.SchedulePreview(3, 10, 30, "다른 알림");
        assertThatThrownBy(() -> resume(current, List.of(replacement), Scope.CURRENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(current, List.of(new SemanticQuery.SchedulePreview(null, null, null, null)), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resume(current, List.of(correct, new SemanticQuery.ActiveCount(true)), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(current.activeTask()).containsExactly(before);
    }

    @Test
    void aMultiInputDraftKeepsItsEarlierValuesWhenAskingForTheNextField() {
        var first = new SemanticQuery.ScheduleInputDraft(null, null, null, "수업 준비");
        var current = waitForCondition(SemanticConversationState.empty(0), first, List.of(), Scope.CURRENT,
                SemanticPendingField.SCHEDULE_DAY);
        var next = new SemanticQuery.ScheduleInputDraft(3, null, null, "수업 준비");
        var narrowed = waitForCondition(current, next, List.of(), Scope.UNSPECIFIED, SemanticPendingField.SCHEDULE_TIME);
        assertThat(narrowed.taskId()).isEqualTo(current.taskId());
        assertThat(narrowed.scopeMention()).isEqualTo(Scope.CURRENT);
        assertThat(narrowed.clarificationField()).isEqualTo(SemanticPendingField.SCHEDULE_TIME);

        var modified = new SemanticQuery.ScheduleInputDraft(3, null, null, "바뀐 문구");
        assertThatThrownBy(() -> waitForCondition(current, modified, List.of(), Scope.CURRENT, SemanticPendingField.SCHEDULE_TIME))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> waitForCondition(current, next, List.of(), Scope.OTHER, SemanticPendingField.SCHEDULE_TIME))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
