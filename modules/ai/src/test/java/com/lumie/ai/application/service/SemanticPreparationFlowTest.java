package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticPendingField;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.*;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.common.exception.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

class SemanticPreparationFlowTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticTurnPersistencePort persistence=mock(SemanticTurnPersistencePort.class);
    private final SemanticDomainReader reader=mock(SemanticDomainReader.class);
    private final SemanticAuthorizationService policy=mock(SemanticAuthorizationService.class);
    private final SemanticStateStore states=new SemanticStateStore();
    private final SemanticExecutionService service=new SemanticExecutionService(persistence,states,new SemanticEvidenceStore(),policy,SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());
    private final AccessScope scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private final PendingSlot slot=new PendingSlot(0,Slot.CLASS,0);
    private ChatbotTurn turn;
    private String token;

    @BeforeEach void initialize() {
        var conversation=new ChatbotConversation(41L,"synthetic",Instant.now().plusSeconds(3600));
        ReflectionTestUtils.setField(conversation,"id",3L);
        turn=new ChatbotTurn(conversation,41L,"synthetic-turn","fingerprint","수업 조회",null,Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(turn,"id",12L);
        token=turn.claim(Instant.now(),Instant.now().plusSeconds(60));
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation));
        when(policy.current(41L)).thenReturn(scope);
        when(reader.supports(any())).thenReturn(true);
        when(reader.authorize(any(),eq(scope))).thenReturn(true);
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(true);
        when(reader.authorizeReference(any(),any(),eq(scope))).thenReturn(true);
    }
    private Prepared prepare(SemanticQuery query,Material material) {
        when(reader.prepare(eq(query),eq(0),eq(scope),any())).thenReturn(material);
        return service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(query)));
    }
    private void complete(Template template,List<String> ids) {
        service.complete(new Complete(12L,1,token,"synthetic-complete","completed",ids,template,null));
    }
    @Test void aNextPageWithoutAnApprovedCursorProducesABoundedNoReadAnswer() {
        var query=new SemanticQuery.ActiveList(true,0);
        var before=states.load(turn.getConversation()).state();
        var current=states.write(turn.getConversation(),before.contextVersion(),SemanticContextTransitions.begin(before,List.of(query),Scope.CURRENT));
        var result=service.prepare(12L,new Prepare(1,token,current.contextVersion(),Mode.NEXT_PAGE,Scope.UNSPECIFIED,List.of(query)));
        assertThat(result.status()).isEqualTo("limited");assertThat(result.plans()).isEmpty();
        complete(Template.CLARIFICATION,List.of());
        assertThat(turn.getResponseJson().path("templateCode").asText()).isEqualTo("limited");
        assertThat(turn.getResponseJson().path("text").asText()).contains("페이지","조건","좁혀");
        verify(reader,never()).prepare(any(),anyInt(),any(),any());
        verify(reader,never()).read(any(),any());
    }
    @Test void missingTargetKeepsTheOriginalTaskAfterTheClarificationMessageCompletes() {
        var query=new SemanticQuery.ClassMembers(null,0);
        var prepared=prepare(query,Material.missing(slot));
        assertThat(prepared.status()).isEqualTo("clarification");
        assertThat(prepared.plans()).isEmpty();
        complete(Template.CLARIFICATION,List.of());
        var state=states.load(turn.getConversation()).state();
        assertThat(state.activeTask()).containsExactly(query);
        assertThat(state.phase()).isEqualTo(Phase.WAITING_FOR_TARGET);
        assertThat(turn.getResponseJson().path("text").asText()).contains("반");
        verify(reader,never()).read(any(),any());
    }
    @Test
    void failedResumeKeepsTheCommittedClarificationForTheNextAttempt() {
        var question = new SemanticQuery.ClassMembers(null, 0);
        prepare(question, Material.missing(slot));
        complete(Template.CLARIFICATION, List.of());
        var committed = states.load(turn.getConversation()).state();
        nextTurn("A반");

        var answer = new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반", false), 0);
        var target = new Resource(Kind.CLASS, 301, "A반", List.of());
        when(reader.prepare(eq(answer), eq(0), eq(scope), any()))
                .thenReturn(Material.ready("enrolled_students", List.of(new Binding(slot, target))));
        var result = service.prepare(12L, new Prepare(1, token, committed.contextVersion(),
                Mode.RESUME, Scope.UNSPECIFIED, List.of(answer)));
        assertThat(result.status()).isEqualTo("ready");
        assertThat(states.load(turn.getConversation()).state()).isEqualTo(committed);

        var now = Instant.now();
        turn.scheduleRetry(now.plusSeconds(45));
        token = turn.claim(now, now.plusSeconds(15));
        var retried = service.prepare(12L, new Prepare(2, token, committed.contextVersion(),
                Mode.RESUME, Scope.UNSPECIFIED, List.of(answer)));
        assertThat(retried.status()).isEqualTo("ready");
        assertThat(retried.plans()).extracting(PlanView::query).containsExactly(answer);
    }

    @Test void noMatchingClassIsNotRenderedAsAnEmptyExistingClass() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("없는 반",false),0);
        assertThat(prepare(query,Material.notFound(slot)).status()).isEqualTo("not_found");
        complete(Template.CLARIFICATION,List.of());
        assertThat(turn.getResponseJson().path("text").asText()).contains("일치하는").doesNotContain("0명");
        verify(reader,never()).read(any(),any());
    }
    @Test void ambiguousNamesPublishOnlyOpaqueChoicesAndKeepThePendingTask() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        var choices=List.of(new Choice("choice-a",new Resource(Kind.CLASS,301,"A반",List.of("강사 가"))),
                new Choice("choice-b",new Resource(Kind.CLASS,302,"A반",List.of("강사 나"))));
        var prepared=prepare(query,Material.selection(slot,choices));
        assertThat(prepared.status()).isEqualTo("clarification");
        assertThat(prepared.choices()).hasSize(2);
        assertThat(mapper.valueToTree(prepared).findValue("resourceId")).isNull();
        complete(Template.CLARIFICATION,List.of());
        var state=states.load(turn.getConversation()).state();
        assertThat(state.phase()).isEqualTo(Phase.WAITING_FOR_SELECTION);
        assertThat(state.candidateSet().contextVersion()).isEqualTo(state.contextVersion());
        assertThat(turn.getResponseJson().path("choices")).hasSize(2);
        verify(reader,never()).read(any(),any());
    }
    @Test void revokedCandidateIsNotPublishedInACompletedAnswer() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        prepare(query,Material.selection(slot,List.of(new Choice("choice-a",new Resource(Kind.CLASS,301,"A반",List.of())))));
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(false);
        assertThatThrownBy(() -> complete(Template.CLARIFICATION,List.of())).isInstanceOf(BusinessException.class);
        assertThat(turn.getResponseJson()).isNull();
    }
    @Test void historicalChoiceAuthorizationUsesItsOwnQueryAfterTheConversationChanges() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        prepare(query,Material.selection(slot,List.of(new Choice("choice-a",new Resource(Kind.CLASS,301,"A반",List.of())))));
        complete(Template.CLARIFICATION,List.of());
        var current=states.load(turn.getConversation()).state();
        states.write(turn.getConversation(),current.contextVersion(),SemanticContextTransitions.begin(current,List.of(new SemanticQuery.ActiveCount(true))));
        when(reader.authorizeTarget(isA(SemanticQuery.ActiveCount.class),any(),eq(scope))).thenReturn(false);
        when(reader.authorizeReference(isA(SemanticQuery.ActiveCount.class),any(),eq(scope))).thenReturn(false);
        assertThat(service.canView(turn,41L)).isTrue();
        when(reader.authorizeReference(isA(SemanticQuery.ClassMembers.class),eq(new CanonicalReference(Kind.CLASS,301)),eq(scope))).thenReturn(false);
        assertThat(service.canView(turn,41L)).isFalse();
    }
    @Test void anUnauthorizedCandidateIsRejectedBeforeItsHandleIsStored() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);var before=turn.getConversation().getContextJson();
        when(reader.authorizeTarget(any(),any(),eq(scope))).thenReturn(false);
        assertThatThrownBy(() -> prepare(query,Material.selection(slot,List.of(new Choice("pick",new Resource(Kind.CLASS,301,"fixture",List.of())))))).isInstanceOf(BusinessException.class);
        assertThat(turn.getConversation().getContextJson()).isEqualTo(before);assertThat(turn.getEvidenceJson()).isNull();
    }
    @Test void aSlotlessSafetyLimitDoesNotInventAPendingTarget() {
        var query=new SemanticQuery.ActiveList(true,0);var result=prepare(query,Material.limited(null));
        assertThat(result.status()).isEqualTo("limited");assertThat(result.plans()).isEmpty();complete(Template.CLARIFICATION,List.of());
        assertThat(states.load(turn.getConversation()).state().pendingSlots()).isEmpty();
        assertThat(turn.getResponseJson().path("templateCode").asText()).isEqualTo("limited");verify(reader,never()).read(any(),any());
    }
    @Test void aCandidateAnswerIsHiddenWhenItsHistoricalActorCoverageIsLost() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        prepare(query,Material.selection(slot,List.of(new Choice("pick",new Resource(Kind.CLASS,301,"fixture",List.of())))));complete(Template.CLARIFICATION,List.of());
        when(policy.current(41L)).thenReturn(new AccessScope(7,42,"OWNER",List.of(),List.of(),true));
        assertThat(service.canView(turn,41L)).isFalse();
    }
    @Test void aPendingNoticeCannotBeReplayedOrCompletedAfterItsAuthorityIsLost() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        prepare(query,Material.selection(slot,List.of(new Choice("pick",new Resource(Kind.CLASS,301,"fixture",List.of())))));
        var evidence=turn.getEvidenceJson().deepCopy();var context=turn.getConversation().getContextJson();
        when(policy.current(41L)).thenReturn(new AccessScope(7,41,"INSTRUCTOR",List.of(),List.of(),true));
        assertThatThrownBy(() -> service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(query)))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> complete(Template.CLARIFICATION,List.of())).isInstanceOf(BusinessException.class);
        assertThat(service.canView(turn,41L)).isFalse();
        assertThat(turn.getEvidenceJson()).isEqualTo(evidence);assertThat(turn.getConversation().getContextJson()).isEqualTo(context);
        assertThat(turn.getResponseJson()).isNull();assertThat(turn.getStatus()).isEqualTo("PROCESSING");
        verify(reader,never()).read(any(),any());
    }

    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(strings={"missing","selection"})
    void successfulFactsAndAnUnresolvedAssignmentRetainBothTaskOutcomes(String unresolved) {
        var count=new SemanticQuery.ActiveCount(true);var assignment=new SemanticQuery.FindAssignment(null);
        var pending=new PendingSlot(1,Slot.ASSIGNMENT,0);
        var choices=List.of(new Choice("assignment-pick",new Resource(Kind.ASSIGNMENT,601,"assignment",List.of())));
        when(reader.prepare(eq(count),eq(0),eq(scope),any())).thenReturn(Material.ready("active_students",List.of()));
        when(reader.prepare(eq(assignment),eq(1),eq(scope),any())).thenReturn(unresolved.equals("missing")?Material.missing(pending):Material.selection(pending,choices));
        when(reader.valueType(count)).thenAnswer(call -> Count.class);
        when(reader.authorizeCanonical(any(),anyString(),anyList(),eq(scope))).thenReturn(true);
        var prepared=service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(count,assignment)));
        assertThat(prepared.status()).isEqualTo("partial");assertThat(prepared.plans()).hasSize(1);
        var result=new Result(count.metric(),count,"active_students",List.of(),new Count(3),scope,Instant.now(),true);
        when(reader.read(any(),eq(scope))).thenReturn(result);when(reader.render(result)).thenReturn("활성 학생 3명");
        var read=service.read(12L,new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),count,"count"));
        complete(Template.EVIDENCE,List.of(read.evidenceId()));
        assertThat(turn.getResponseJson().path("text").asText()).contains("활성 학생 3명","과제");
        assertThat(turn.getResponseJson().path("count").asInt()).isEqualTo(3);
        var saved=states.load(turn.getConversation()).state();
        assertThat(saved.phase()).isEqualTo(unresolved.equals("missing")?Phase.WAITING_FOR_TARGET:Phase.WAITING_FOR_SELECTION);
        assertThat(saved.activeTask()).containsExactly(count,assignment);
        assertThat(service.canView(turn,41L)).isTrue();
        if (unresolved.equals("selection")) {
            assertThat(turn.getResponseJson().path("choices").get(0).path("handle").asText()).isEqualTo("assignment-pick");
            assertThat(turn.getResponseJson().findValue("resourceId")).isNull();
        } else assertThat(turn.getResponseJson().findValue("choices")).isNull();
        verify(reader,times(1)).read(any(),eq(scope));
    }

    @Test void twoSuccessfulMetricsKeepBothFactsWithoutInventingASingleAggregate() {
        var count=new SemanticQuery.ActiveCount(true);var list=new SemanticQuery.ActiveList(true,0);
        when(reader.prepare(eq(count),eq(0),eq(scope),any())).thenReturn(Material.ready("active_students",List.of()));
        when(reader.prepare(eq(list),eq(1),eq(scope),any())).thenReturn(Material.ready("active_students",List.of()));
        when(reader.valueType(count)).thenAnswer(call -> Count.class);when(reader.valueType(list)).thenAnswer(call -> Students.class);
        when(reader.authorizeCanonical(any(),anyString(),anyList(),eq(scope))).thenReturn(true);
        var prepared=service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(count,list)));
        var countResult=new Result(count.metric(),count,"active_students",List.of(),new Count(1),scope,Instant.now(),true);
        var rows=new Students(List.of(new StudentRow(111L,"student",true)),1,0,0,50,false,false);
        var listResult=new Result(list.metric(),list,"active_students",List.of(),rows,scope,Instant.now(),true);
        when(reader.read(argThat(plan -> plan!=null && plan.query().equals(count)),eq(scope))).thenReturn(countResult);
        when(reader.read(argThat(plan -> plan!=null && plan.query().equals(list)),eq(scope))).thenReturn(listResult);
        when(reader.render(countResult)).thenReturn("활성 학생 1명");when(reader.render(listResult)).thenReturn("student");
        var first=service.read(12L,new Read(1,token,prepared.contextVersion(),prepared.plans().get(0).id(),count,"count"));
        var second=service.read(12L,new Read(1,token,prepared.contextVersion(),prepared.plans().get(1).id(),list,"list"));
        complete(Template.EVIDENCE,List.of(first.evidenceId(),second.evidenceId()));
        var answer=turn.getResponseJson();assertThat(answer.path("text").asText()).contains("활성 학생 1명","student").doesNotContain("조회하지 못한 항목");
        assertThat(answer.path("scope").asText()).isEqualTo("multiple_read_facts");
        assertThat(answer.findValue("count")).isNull();assertThat(answer.findValue("items")).isNull();
        assertThat(turn.getEvidenceJson().path("scopes")).hasSize(2);assertThat(service.canView(turn,41L)).isTrue();
        verify(reader,times(2)).read(any(),eq(scope));
    }
    @Test void aStoredChoiceWithoutItsTypedQueryCannotBeCompleted() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        prepare(query,Material.selection(slot,List.of(new Choice("pick",new Resource(Kind.CLASS,301,"fixture",List.of())))));
        var store=new SemanticEvidenceStore();var doc=store.load(turn).orElseThrow();var notice=doc.notices().getFirst();
        store.write(turn,new Document(2,doc.generation(),doc.tokenDigest(),doc.taskId(),doc.contextVersion(),doc.prepareFingerprint(),doc.planIds(),doc.evidence(),null,null,
                List.of(new Notice(notice.taskIndex(),notice.resolution(),notice.slot(),notice.choices(),notice.authorization(),null)),doc.preparedState()));
        assertThatThrownBy(() -> complete(Template.CLARIFICATION,List.of())).isInstanceOf(BusinessException.class);
        assertThat(turn.getResponseJson()).isNull();
    }
    @Test void aMalformedReadyNoticeCannotBeRenderedAsAUserAnswer() {
        var query=new SemanticQuery.FindAssignment(null);var pending=new PendingSlot(0,Slot.ASSIGNMENT,0);
        prepare(query,Material.missing(pending));var store=new SemanticEvidenceStore();var doc=store.load(turn).orElseThrow();
        store.write(turn,new Document(2,doc.generation(),doc.tokenDigest(),doc.taskId(),doc.contextVersion(),doc.prepareFingerprint(),doc.planIds(),doc.evidence(),null,null,
                List.of(new Notice(0,Resolution.READY,pending,List.of(),scope,query)),doc.preparedState()));
        var evidence=turn.getEvidenceJson().deepCopy();var context=turn.getConversation().getContextJson();
        assertThatThrownBy(() -> complete(Template.CLARIFICATION,List.of())).isInstanceOf(BusinessException.class);
        assertThat(turn.getResponseJson()).isNull();assertThat(turn.getEvidenceJson()).isEqualTo(evidence);
        assertThat(turn.getConversation().getContextJson()).isEqualTo(context);assertThat(turn.getStatus()).isEqualTo("PROCESSING");
    }
    @Test void noCursorPageRequestCannotEraseAnUnresolvedSelection() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        prepare(query,Material.selection(slot,List.of(new Choice("choice-a",new Resource(Kind.CLASS,301,"A반",List.of())))));
        complete(Template.CLARIFICATION,List.of());
        var before=states.load(turn.getConversation()).state();
        nextTurn("다음 페이지");
        var result=service.prepare(12L,new Prepare(1,token,before.contextVersion(),Mode.NEXT_PAGE,Scope.UNSPECIFIED,List.of(query)));
        assertThat(result.plans()).isEmpty();complete(Template.CLARIFICATION,List.of());
        var after=states.load(turn.getConversation()).state();
        assertThat(after.phase()).isEqualTo(Phase.WAITING_FOR_SELECTION);
        assertThat(after.candidateSet()).isNotNull();
        assertThat(after.candidateSet().choices()).isEqualTo(before.candidateSet().choices());
        assertThat(after.candidateSet().expiresAt()).isEqualTo(before.candidateSet().expiresAt());
        assertThat(after.activeTask()).isEqualTo(before.activeTask());
    }

    private void nextTurn(String message) {
        var conversation=turn.getConversation();
        turn=new ChatbotTurn(conversation,41L,"next-turn","next-fingerprint",message,null,Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(turn,"id",12L);
        token=turn.claim(Instant.now(),Instant.now().plusSeconds(60));
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
    }
    @Test
    void anIncorrectClassQualifierDoesNotReplaceThePendingStudentScoreRequest() {
        var studentSlot = new PendingSlot(0, Slot.STUDENT, 0);
        var exam = new SemanticQuery.Target("기말고사", false);
        var original = new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("가상 학생", false, null), exam, 0);
        prepare(original, Material.missing(studentSlot));
        complete(Template.CLARIFICATION, List.of());
        var pending = states.load(turn.getConversation()).state();
        nextTurn("없는 반이요");
        var incorrect = new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("가상 학생", false, "없는 반"), exam, 0);
        when(reader.prepare(eq(incorrect), eq(0), eq(scope), any())).thenReturn(Material.notFound(studentSlot));
        var rejected = service.prepare(12L, new Prepare(1, token, pending.contextVersion(),
                Mode.RESUME, Scope.UNSPECIFIED, List.of(incorrect)));
        assertThat(rejected.status()).isEqualTo("not_found");
        assertThat(rejected.taskId()).isEqualTo(pending.taskId());
        assertThat(rejected.plans()).isEmpty();
        complete(Template.CLARIFICATION, List.of());
        var remaining = states.load(turn.getConversation()).state();
        assertThat(remaining.activeTask()).containsExactly(original);
        assertThat(remaining.pendingSlots()).containsExactly(studentSlot);
        assertThat(remaining.selectedRefs()).isEmpty();

        nextTurn("A반이요");
        var corrected = new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("가상 학생", false, "A반"), exam, 0);
        var refs = List.of(
                new Binding(studentSlot, new Resource(Kind.STUDENT, 41L, "가상 학생", List.of("A반"))),
                new Binding(new PendingSlot(0, Slot.EXAM, 0), new Resource(Kind.EXAM, 51L, "기말고사", List.of())));
        when(reader.prepare(eq(corrected), eq(0), eq(scope), any())).thenReturn(Material.ready("student_exam_results", refs));
        var resolved = service.prepare(12L, new Prepare(1, token, remaining.contextVersion(),
                Mode.RESUME, Scope.UNSPECIFIED, List.of(corrected)));
        assertThat(resolved.status()).isEqualTo("ready");
        assertThat(resolved.taskId()).isEqualTo(pending.taskId());
        assertThat(resolved.plans()).extracting(PlanView::query).containsExactly(corrected);
        verify(reader, never()).read(any(), any());
    }

    @Test void missingExamCanBeSuppliedWithoutLosingClassPredicateOrTaskIdentity() {
        var examSlot=new PendingSlot(0,Slot.EXAM,0);
        var query=new SemanticQuery.ExamStatistics(null,List.of(new SemanticQuery.Target("A반",false)),new SemanticQuery.ScorePredicate("lt",80));
        prepare(query,Material.missing(examSlot));
        complete(Template.CLARIFICATION,List.of());
        var before=states.load(turn.getConversation()).state();
        nextTurn("진단평가 E1");
        var supplied=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("진단평가 E1",false),query.classScope(),query.scorePredicate());
        var refs=List.of(new Binding(examSlot,new Resource(Kind.EXAM,501,"진단평가 E1",List.of())),new Binding(new PendingSlot(0,Slot.CLASS_SCOPE,0),new Resource(Kind.CLASS,301,"A반",List.of())));
        when(reader.prepare(eq(supplied),eq(0),eq(scope),any())).thenReturn(Material.ready("exam_results",refs));
        var result=service.prepare(12L,new Prepare(1,token,before.contextVersion(),Mode.RESUME,Scope.UNSPECIFIED,List.of(supplied)));
        assertThat(result.status()).isEqualTo("ready");
        assertThat(result.taskId()).isEqualTo(before.taskId());
        assertThat(result.plans().getFirst().query()).isEqualTo(supplied);
        assertThat(mapper.valueToTree(states.load(turn.getConversation()).state()).path("scopeMention").asText()).isEqualTo("current");
    }
    @Test void resumeCannotChangeTheMetricOrRemoveOriginalFilters() {
        var query=new SemanticQuery.ExamStatistics(null,List.of(new SemanticQuery.Target("A반",false)),new SemanticQuery.ScorePredicate("lt",80));
        prepare(query,Material.missing(new PendingSlot(0,Slot.EXAM,0)));
        complete(Template.CLARIFICATION,List.of());
        var before=states.load(turn.getConversation()).state();
        nextTurn("진단평가 E1");
        var withoutFilters=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("진단평가 E1",false),List.of(),null);
        assertThatThrownBy(() -> service.prepare(12L,new Prepare(1,token,before.contextVersion(),Mode.RESUME,Scope.UNSPECIFIED,List.of(withoutFilters)))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.prepare(12L,new Prepare(1,token,before.contextVersion(),Mode.RESUME,Scope.UNSPECIFIED,List.of(new SemanticQuery.ActiveCount(true))))).isInstanceOf(BusinessException.class);
        assertThat(states.load(turn.getConversation()).state()).isEqualTo(before);
    }
    @Test void newTaskStoresTheScopeMentionAndResumeCannotReplaceIt() {
        var query=new SemanticQuery.ClassMembers(null,0);
        prepare(query,Material.missing(slot));
        complete(Template.CLARIFICATION,List.of());
        var before=states.load(turn.getConversation()).state();
        assertThat(mapper.valueToTree(before).path("scopeMention").asText()).isEqualTo("current");
        nextTurn("다른 학원 A반");
        var supplied=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        assertThatThrownBy(() -> service.prepare(12L,new Prepare(1,token,before.contextVersion(),Mode.RESUME,Scope.OTHER,List.of(supplied)))).isInstanceOf(BusinessException.class);
        assertThat(states.load(turn.getConversation()).state()).isEqualTo(before);
    }

    @Test void scoreRefinementKeepsTheCanonicalExamClassAndOriginalScope() {
        var query=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("E1",false),List.of(new SemanticQuery.Target("A반",false)),null);
        var refs=List.of(new Binding(new PendingSlot(0,Slot.EXAM,0),new Resource(Kind.EXAM,501,"E1",List.of())),new Binding(new PendingSlot(0,Slot.CLASS_SCOPE,0),new Resource(Kind.CLASS,301,"A반",List.of())));
        prepare(query,Material.ready("official_exam_results",refs));
        complete(Template.CLARIFICATION,List.of());
        var before=states.load(turn.getConversation()).state();
        nextTurn("80점 미만만");
        var refined=new SemanticQuery.ExamStatistics(query.exam(),query.classScope(),new SemanticQuery.ScorePredicate("lt",80));
        when(reader.prepare(eq(refined),eq(0),eq(scope),any())).thenReturn(Material.ready("official_exam_results",refs));
        var result=service.prepare(12L,new Prepare(1,token,before.contextVersion(),Mode.REFINE,Scope.UNSPECIFIED,List.of(refined)));
        assertThat(result.status()).isEqualTo("ready");
        assertThat(states.load(turn.getConversation()).state()).isEqualTo(before);
        var state=new SemanticEvidenceStore().load(turn).orElseThrow().preparedState();
        assertThat(state.taskId()).isEqualTo(before.taskId());
        assertThat(state.selectedRefs()).containsExactlyElementsOf(refs);
        assertThat(state.plans().getFirst().query()).isEqualTo(refined);
        assertThat(state.scopeMention()).isEqualTo(Scope.CURRENT);
        assertThat(state.plans().getFirst().id()).isNotEqualTo(before.plans().getFirst().id());
    }
    @Test void scoreRefinementCannotReplaceTheExamOrClassCohort() {
        var query=new SemanticQuery.ExamStatistics(null,List.of(new SemanticQuery.Target("A반",false)),null);
        prepare(query,Material.missing(new PendingSlot(0,Slot.EXAM,0)));
        complete(Template.CLARIFICATION,List.of());
        var before=states.load(turn.getConversation()).state();
        nextTurn("80점 미만만");
        var changed=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("E2",false),List.of(),new SemanticQuery.ScorePredicate("lt",80));
        assertThatThrownBy(() -> service.prepare(12L,new Prepare(1,token,before.contextVersion(),Mode.REFINE,Scope.UNSPECIFIED,List.of(changed)))).isInstanceOf(BusinessException.class);
        assertThat(states.load(turn.getConversation()).state()).isEqualTo(before);
    }

    @Test void repeatBuildsANewPlanForTheCurrentTaskAndPreservesCanonicalTargets() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        var refs=List.of(new Binding(slot,new Resource(Kind.CLASS,301,"A반",List.of())));
        prepare(query,Material.ready("class_members",refs));
        complete(Template.CLARIFICATION,List.of());
        var before=states.load(turn.getConversation()).state();
        nextTurn("현재 기준으로 다시 확인해줘");
        var result=service.prepare(12L,new Prepare(1,token,before.contextVersion(),Mode.REPEAT,Scope.UNSPECIFIED,List.of(query)));
        assertThat(result.taskId()).isEqualTo(before.taskId());
        assertThat(result.plans()).hasSize(1);
        assertThat(result.plans().getFirst().id()).isNotEqualTo(before.plans().getFirst().id());
        assertThat(states.load(turn.getConversation()).state().selectedRefs()).containsExactlyElementsOf(refs);
        assertThat(states.load(turn.getConversation()).state().scopeMention()).isEqualTo(Scope.CURRENT);
    }
    @Test void repeatCannotChangeTheCurrentMetricOrOriginalScope() {
        var query=new SemanticQuery.ClassMembers(null,0);
        prepare(query,Material.missing(slot));
        complete(Template.CLARIFICATION,List.of());
        var before=states.load(turn.getConversation()).state();
        nextTurn("다시 확인해줘");
        assertThatThrownBy(() -> service.prepare(12L,new Prepare(1,token,before.contextVersion(),Mode.REPEAT,Scope.UNSPECIFIED,List.of(new SemanticQuery.ActiveCount(true))))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.prepare(12L,new Prepare(1,token,before.contextVersion(),Mode.REPEAT,Scope.OTHER,List.of(query)))).isInstanceOf(BusinessException.class);
        assertThat(states.load(turn.getConversation()).state()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"account_display_name", "assignment_submission_score"})
    void principalReadRequiresItsSpecificPendingClarification(String operation) {
        boolean account = operation.equals("account_display_name");
        SemanticQuery initial = account ? new SemanticQuery.CurrentAccountDetails(null)
                : new SemanticQuery.AssignmentAtomicRead(SemanticQuery.AssignmentAtomicOperation.SUBMISSION_SCORE, "11", null, null);
        SemanticQuery supplied = account ? new SemanticQuery.CurrentAccountDetails(SemanticQuery.AccountProjection.DISPLAY_NAME)
                : new SemanticQuery.AssignmentAtomicRead(SemanticQuery.AssignmentAtomicOperation.SUBMISSION_SCORE, "11", "21", null);
        var field = account ? SemanticPendingField.AUTH_READ_DETAIL : SemanticPendingField.ASSIGNMENT_STUDENT_REF;
        String population = account ? "authenticated_account" : "assignment_atomic_read";
        assertThatThrownBy(() -> service.prepare(12L, new Prepare(1, token, 0L, Mode.NEW, Scope.CURRENT, List.of(supplied))))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.prepare(12L, new Prepare(1, token, 0L, Mode.RESUME, Scope.CURRENT, List.of(supplied))))
                .isInstanceOf(BusinessException.class);
        verify(reader, never()).prepare(any(), anyInt(), any(), any());

        when(policy.currentPrincipal(41L)).thenReturn(scope);
        when(reader.prepare(eq(initial), eq(0), eq(scope), any())).thenReturn(Material.ready(population, List.of()));
        when(reader.authorizeCanonical(eq(initial), eq(population), eq(List.of()), eq(scope))).thenReturn(true);
        service.conclude(12L, new Conclude(1, token, 0L, "clarify", Template.CLARIFICATION, Scope.CURRENT,
                Disposition.WAIT_FOR_CONDITION, List.of(), initial, field));
        var pending = states.load(turn.getConversation()).state();
        assertThat(pending.phase()).isEqualTo(Phase.WAITING_FOR_CONSTRAINT);
        assertThat(pending.clarificationField()).isEqualTo(field);
        nextTurn(account ? "표시 이름이요" : "21번 학생이요");
        assertThatThrownBy(() -> service.prepare(12L, new Prepare(1, token, pending.contextVersion(),
                Mode.REFINE, Scope.CURRENT, List.of(supplied)))).isInstanceOf(BusinessException.class);
        when(reader.prepare(eq(supplied), eq(0), eq(scope), any())).thenReturn(Material.ready(population, List.of()));
        var prepared = service.prepare(12L, new Prepare(1, token, pending.contextVersion(),
                Mode.RESUME, Scope.UNSPECIFIED, List.of(supplied)));
        assertThat(prepared.plans()).extracting(PlanView::query).containsExactly(supplied);
        assertThat(prepared.taskId()).isEqualTo(pending.taskId());
        verify(reader, never()).read(any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void missingConditionIsOnlySavedAfterThePreparedReadHasAuthority(boolean readerReturnsPlan) {
        var query = new SemanticQuery.CurrentAccountDetails(null);
        when(policy.currentPrincipal(41L)).thenReturn(scope);
        when(reader.prepare(eq(query), eq(0), eq(scope), any())).thenReturn(
                readerReturnsPlan ? Material.ready("authenticated_account", List.of()) : Material.limited(null));
        when(reader.authorizeCanonical(eq(query), eq("authenticated_account"), eq(List.of()), eq(scope))).thenReturn(false);
        service.conclude(12L, new Conclude(1, token, 0L, "blocked-clarification", Template.CLARIFICATION, Scope.CURRENT,
                Disposition.WAIT_FOR_CONDITION, List.of(), query, SemanticPendingField.AUTH_READ_DETAIL));
        var state = states.load(turn.getConversation()).state();
        assertThat(state.phase()).isEqualTo(Phase.COMPLETED);
        assertThat(state.activeTask()).isEmpty();
        assertThat(state.clarificationField()).isNull();
        verify(reader, never()).read(any(), any());
    }

    @Test
    void partialReminderInputCannotPrepareAReadOrApproval() {
        var draft = new SemanticQuery.ScheduleInputDraft(3, 9, 30, null);
        assertThatThrownBy(() -> service.prepare(12L, new Prepare(1, token, 0L, Mode.NEW, Scope.CURRENT, List.of(draft))))
                .isInstanceOf(BusinessException.class);
        assertThat(states.load(turn.getConversation()).state().activeTask()).isEmpty();
        verifyNoInteractions(reader);
    }
}
