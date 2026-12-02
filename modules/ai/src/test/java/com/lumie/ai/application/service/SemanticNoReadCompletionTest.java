package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.*;
import com.lumie.ai.application.dto.response.SemanticConversationState;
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

class SemanticNoReadCompletionTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticStateStore states=new SemanticStateStore();
    private final SemanticTurnPersistencePort persistence=mock(SemanticTurnPersistencePort.class);
    private final SemanticDomainReader reader=mock(SemanticDomainReader.class);
    private final SemanticAuthorizationService policy=mock(SemanticAuthorizationService.class);
    private final SemanticExecutionService service=new SemanticExecutionService(persistence,states,new SemanticEvidenceStore(),policy,SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());
    private final AccessScope scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private ChatbotTurn turn;
    private String token;
    @BeforeEach void initialize() {
        var conversation=new ChatbotConversation(41L,"synthetic",Instant.now().plusSeconds(3600));
        ReflectionTestUtils.setField(conversation,"id",3L);
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        var state=SemanticContextTransitions.begin(states.load(conversation).state(),List.of(query),Scope.CURRENT);
        var plan=new ResolvedPlan(java.util.UUID.randomUUID(),0,query,List.of(new Binding(new PendingSlot(0,Slot.CLASS,0),new Resource(Kind.CLASS,301,"A반",List.of()))),"class_members",scope.stamp());
        states.write(conversation,0,SemanticContextTransitions.resolved(state,List.of(plan)));
        turn=new ChatbotTurn(conversation,41L,"synthetic-turn","fingerprint","미지원 질문",null,Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(turn,"id",12L);
        token=turn.claim(Instant.now(),Instant.now().plusSeconds(60));
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation));
        when(policy.current(41L)).thenReturn(scope);
    }
    private Conclude request(Template template,Disposition disposition) {
        return new Conclude(1,token,turn.getConversation().getContextVersion(),"no-read",template,Scope.CURRENT,disposition);
    }
    @Test void typedMissingFieldsAreRenderedByTheServerAndBoundToIdempotency() throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode body=mapper.valueToTree(request(Template.CLARIFICATION,Disposition.RESET_TASK));
        body.putArray("clarificationFields").add("target").add("period");
        var request=mapper.treeToValue(body,Conclude.class);
        var first=service.conclude(12L,request);
        assertThat(turn.getResponseJson().path("text").asText()).contains("대상","기간");
        assertThat(service.conclude(12L,request)).isEqualTo(first);
        body.putArray("clarificationFields").add("target");
        var changed=mapper.treeToValue(body,Conclude.class);
        assertThatThrownBy(() -> service.conclude(12L,changed)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(reader);
    }
    @Test void missingFieldMetadataCannotCarryDuplicatesUnknownFieldsOrOtherTemplates() throws Exception {
        var base=request(Template.CLARIFICATION,Disposition.RESET_TASK);
        assertThatThrownBy(() -> new Conclude(1,token,base.contextVersion(),"no-read",Template.CLARIFICATION,Scope.CURRENT,
                Disposition.RESET_TASK,List.of(ClarificationField.PERIOD,ClarificationField.PERIOD))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Conclude(1,token,base.contextVersion(),"no-read",Template.UNSUPPORTED,Scope.CURRENT,
                Disposition.RESET_TASK,List.of(ClarificationField.PERIOD))).isInstanceOf(IllegalArgumentException.class);
        com.fasterxml.jackson.databind.node.ObjectNode body=mapper.valueToTree(base);
        body.putArray("clarificationFields").add("tenant_id");
        assertThatThrownBy(() -> mapper.treeToValue(body,Conclude.class)).isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
        verifyNoInteractions(reader);
    }
    @Test void aCompletedAnnouncementDraftCanBeCancelledOnceWithoutExecutingAnyReadOrWrite() {
        var conversation = turn.getConversation();
        var current = states.load(conversation).state();
        var draft = new SemanticQuery.AnnouncementDraft("휴강", "내일 쉽니다");
        var plan = new ResolvedPlan(java.util.UUID.randomUUID(), 0, draft, List.of(), "announcement_draft", scope.stamp());
        var completed = new com.lumie.ai.application.dto.response.SemanticConversationState(
                2, current.contextVersion(), Phase.COMPLETED, java.util.UUID.randomUUID(), List.of(draft), List.of(),
                List.of(), null, null, List.of(plan), List.of(plan), ReferenceTask.empty(), Scope.CURRENT);
        states.write(conversation, current.contextVersion(), completed);
        var request = request(Template.DRAFT_CANCELLED, Disposition.RESET_TASK);
        var receipt = service.conclude(12L, request);
        assertThat(turn.getResponseJson().path("text").asText()).contains("초안을 취소", "게시되지 않았습니다");
        assertThat(states.load(conversation).state().activeTask()).isEmpty();
        assertThat(service.conclude(12L, request)).isEqualTo(receipt);
        verifyNoInteractions(reader);
    }

    @Test void reviewSelectionPolicyConcludesWithoutAContentRead() {
        var request = request(Template.REVIEW_DELETE_NEEDS_SELECTION, Disposition.RESET_TASK);
        var receipt = service.conclude(12L, request);
        assertThat(receipt.status()).isEqualTo("completed");
        assertThat(turn.getResponseJson().path("text").asText())
                .contains("삭제할 리뷰를 확정할 수 없습니다", "삭제된 리뷰는 없습니다");
        verifyNoInteractions(reader);
    }

    @Test void cancellationTemplateCannotClaimThatAnUnrelatedTaskWasCancelled() {
        var before = turn.getConversation().getContextJson().deepCopy();
        assertThatThrownBy(() -> service.conclude(12L, request(Template.DRAFT_CANCELLED, Disposition.RESET_TASK)))
                .isInstanceOf(BusinessException.class);
        assertThat(turn.getConversation().getContextJson()).isEqualTo(before);
        assertThat(turn.getStatus()).isEqualTo("PROCESSING");
        verifyNoInteractions(reader);
    }

    @Test void unsupportedConclusionCreatesNoReadEvidenceAndInvalidatesOlderTargets() {
        service.conclude(12L,request(Template.UNSUPPORTED,Disposition.RESET_TASK));
        assertThat(turn.getStatus()).isEqualTo("COMPLETED");
        assertThat(turn.getResponseJson().path("templateCode").asText()).isEqualTo("unsupported");
        assertThat(turn.getResponseJson().has("count")).isFalse();
        var state=states.load(turn.getConversation()).state();
        assertThat(state.activeTask()).isEmpty();
        assertThat(state.selectedRefs()).isEmpty();
        assertThat(state.referenceTask().bindings()).isEmpty();
        assertThat(turn.getEvidenceJson().path("planIds")).isEmpty();
        assertThat(turn.getEvidenceJson().path("evidence")).isEmpty();
        assertThat(turn.getEvidenceJson().path("documentType").asText()).isEqualTo("output_authorization");
        assertThat(turn.getAttemptToken()).isNull();
        verifyNoInteractions(reader);
        verify(policy,never()).current(any());
    }
    @Test void anExactDuplicateConclusionIsIdempotentButAChangedPayloadIsRejected() {
        var request=request(Template.UNSUPPORTED,Disposition.RESET_TASK);
        var first=service.conclude(12L,request);
        long version=turn.getConversation().getContextVersion();
        assertThat(service.conclude(12L,request)).isEqualTo(first);
        assertThat(turn.getConversation().getContextVersion()).isEqualTo(version);
        assertThatThrownBy(() -> service.conclude(12L,new Conclude(1,token,request.contextVersion(),"no-read",Template.LIMITED,Scope.CURRENT,Disposition.RESET_TASK))).isInstanceOf(BusinessException.class);
    }
    @Test void clarificationCanPreserveTheExactPendingTaskAndScoreConditions() {
        var current=states.load(turn.getConversation()).state();
        var query=new SemanticQuery.ExamStatistics(null,List.of(new SemanticQuery.Target("A반",false)),new SemanticQuery.ScorePredicate("lt",80));
        var waiting=SemanticContextTransitions.waitForTarget(SemanticContextTransitions.begin(current,List.of(query),Scope.CURRENT),new PendingSlot(0,Slot.EXAM,0));
        var before=states.write(turn.getConversation(),current.contextVersion(),waiting);
        service.conclude(12L,request(Template.CLARIFICATION,Disposition.KEEP_PENDING));
        assertThat(states.load(turn.getConversation()).state()).isEqualTo(before);
        verifyNoInteractions(reader);
    }
    @Test void staleVersionAndWrongAttemptCannotCompleteOrChangeTheTask() {
        var before=turn.getConversation().getContextJson().deepCopy();
        assertThatThrownBy(() -> service.conclude(12L,new Conclude(1,token,0L,"no-read",Template.UNSUPPORTED,Scope.CURRENT,Disposition.RESET_TASK))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.conclude(12L,new Conclude(1,"wrong-token",1L,"no-read",Template.UNSUPPORTED,Scope.CURRENT,Disposition.RESET_TASK))).isInstanceOf(BusinessException.class);
        assertThat(turn.getConversation().getContextJson()).isEqualTo(before);
        assertThat(turn.getStatus()).isEqualTo("PROCESSING");
    }
    @Test void foreignScopeCanOnlyConcludeAsLimitedAndFactsAreNeverAccepted() {
        assertThatThrownBy(() -> service.conclude(12L,new Conclude(1,token,1L,"no-read",Template.UNSUPPORTED,Scope.OTHER,Disposition.RESET_TASK))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new Conclude(1,token,1L,"no-read",Template.EVIDENCE,Scope.CURRENT,Disposition.RESET_TASK)).isInstanceOf(IllegalArgumentException.class);
        service.conclude(12L,new Conclude(1,token,1L,"no-read",Template.LIMITED,Scope.OTHER,Disposition.RESET_TASK));
        assertThat(turn.getResponseJson().path("templateCode").asText()).isEqualTo("limited");
    }
    @Test void aPreparedAttemptCannotDiscardItsPlanThroughTheNoReadEndpoint() {
        var current=states.load(turn.getConversation()).state();
        new SemanticEvidenceStore().write(turn,new Document(2,1,"prepared-document",current.taskId(),current.contextVersion(),"prepared",current.plans().stream().map(ResolvedPlan::id).toList(),List.of(),null,null,List.of()));
        assertThatThrownBy(() -> service.conclude(12L,request(Template.UNSUPPORTED,Disposition.RESET_TASK))).isInstanceOf(BusinessException.class);
        assertThat(turn.getStatus()).isEqualTo("PROCESSING");
    }

    @Test void noReadConclusionStillRequiresFreshAccountAuthority() {
        doThrow(new com.lumie.ai.domain.exception.AiException(com.lumie.ai.domain.exception.AiErrorCode.SEMANTIC_ACCESS_DENIED)).when(policy).requireActiveActor(41L);
        assertThatThrownBy(() -> service.conclude(12L,request(Template.UNSUPPORTED,Disposition.RESET_TASK))).isInstanceOf(BusinessException.class);
        assertThat(turn.getStatus()).isEqualTo("PROCESSING");
        verifyNoInteractions(reader);
    }
    @Test void aNoReadConclusionCannotBeAcknowledgedByTheReadCallback() {
        service.conclude(12L,request(Template.UNSUPPORTED,Disposition.RESET_TASK));
        var proof=turn.getEvidenceJson().deepCopy();
        assertThatThrownBy(() -> service.complete(new Complete(12L,1,token,"no-read","completed",List.of(),Template.CLARIFICATION,null))).isInstanceOf(BusinessException.class);
        assertThat(turn.getEvidenceJson()).isEqualTo(proof);assertThat(turn.getResponseJson().path("templateCode").asText()).isEqualTo("unsupported");
    }
    @Test void exactLegacyNoReadReplayCompactsWithoutMutatingContextOrAnswer() {
        var request=request(Template.UNSUPPORTED,Disposition.RESET_TASK);service.conclude(12L,request);
        var proof=turn.getEvidenceJson().deepCopy();var answer=turn.getResponseJson().deepCopy();
        long version=turn.getConversation().getContextVersion();var task=states.load(turn.getConversation()).state().taskId();
        new SemanticEvidenceStore().write(turn,new Document(2,1,proof.path("tokenDigest").asText(),task,version,
                "no_read:"+proof.path("completionFingerprint").asText(),List.of(),List.of(),request.completionId(),proof.path("completionFingerprint").asText(),List.of()));
        ReflectionTestUtils.setField(turn,"attemptToken",token);
        assertThat(service.conclude(12L,request).status()).isEqualTo("completed");
        assertThat(turn.getEvidenceJson().path("documentType").asText()).isEqualTo("output_authorization");
        assertThat(turn.getAttemptToken()==null).isTrue();assertThat(turn.getConversation().getContextVersion()).isEqualTo(version);
        assertThat(turn.getResponseJson()).isEqualTo(answer);verifyNoInteractions(reader);
    }
    @ParameterizedTest @ValueSource(strings={"target","selection","constraint","confirmed"})
    void clarificationKeepsOnlyAnExistingPendingWorkflowWithoutRewritingIt(String phase) {
        var current=states.load(turn.getConversation()).state();
        var query=new SemanticQuery.ClassMembers(null,0);var pending=new PendingSlot(0,Slot.CLASS,0);
        var next=SemanticContextTransitions.begin(current,List.of(query),Scope.CURRENT);
        if (phase.equals("target")) next=SemanticContextTransitions.waitForTarget(next,pending);
        else if (phase.equals("selection")) next=SemanticContextTransitions.waitForSelection(next,3,pending,List.of(new Choice("pick",new Resource(Kind.CLASS,301,"fixture",List.of()))),Instant.now().plusSeconds(60));
        else next=new com.lumie.ai.application.dto.response.SemanticConversationState(2,next.contextVersion(),phase.equals("constraint")?Phase.WAITING_FOR_CONSTRAINT:Phase.RESOLVING,next.taskId(),next.activeTask(),
                    phase.equals("confirmed")?List.of(new Binding(pending,new Resource(Kind.CLASS,301,"fixture",List.of()))):List.of(),List.of(),null,null,List.of(),List.of(),ReferenceTask.empty(),Scope.CURRENT);
        var saved=states.write(turn.getConversation(),current.contextVersion(),next);var json=turn.getConversation().getContextJson().deepCopy();
        service.conclude(12L,request(Template.CLARIFICATION,Disposition.KEEP_PENDING));
        assertThat(turn.getConversation().getContextJson()).isEqualTo(json);assertThat(states.load(turn.getConversation()).state()).isEqualTo(saved);verifyNoInteractions(reader);
    }
    @ParameterizedTest @ValueSource(strings={"ready","empty_resolving","wrong_scope"})
    void noReadConclusionCannotPretendThatUnrelatedOrFinishedWorkIsPending(String mismatch) {
        var current=states.load(turn.getConversation()).state();
        if (!mismatch.equals("ready")) {
            var query=new SemanticQuery.ClassMembers(null,0);
            var next=SemanticContextTransitions.begin(current,List.of(query),mismatch.equals("wrong_scope")?Scope.OTHER:Scope.CURRENT);
            if (mismatch.equals("wrong_scope")) next=SemanticContextTransitions.waitForTarget(next,new PendingSlot(0,Slot.CLASS,0));
            states.write(turn.getConversation(),current.contextVersion(),next);
        }
        var before=turn.getConversation().getContextJson().deepCopy();
        assertThatThrownBy(() -> service.conclude(12L,request(Template.CLARIFICATION,Disposition.KEEP_PENDING))).isInstanceOf(BusinessException.class);
        assertThat(turn.getConversation().getContextJson()).isEqualTo(before);assertThat(turn.getStatus()).isEqualTo("PROCESSING");
    }
    @Test void anUnspecifiedClarificationScopePreservesTheExistingPendingTaskScope() {
        var current=states.load(turn.getConversation()).state();var query=new SemanticQuery.ClassMembers(null,0);
        var next=SemanticContextTransitions.waitForTarget(SemanticContextTransitions.begin(current,List.of(query),Scope.CURRENT),new PendingSlot(0,Slot.CLASS,0));
        var saved=states.write(turn.getConversation(),current.contextVersion(),next);var context=turn.getConversation().getContextJson().deepCopy();
        var request=new Conclude(1,token,saved.contextVersion(),"unspecified-clarification",Template.CLARIFICATION,Scope.UNSPECIFIED,Disposition.KEEP_PENDING);
        service.conclude(12L,request);
        assertThat(turn.getConversation().getContextJson()).isEqualTo(context);
        assertThat(states.load(turn.getConversation()).state().scopeMention()).isEqualTo(Scope.CURRENT);
        assertThat(service.conclude(12L,request).status()).isEqualTo("completed");verifyNoInteractions(reader);
    }
    @ParameterizedTest @ValueSource(strings={"CLARIFICATION","LIMITED","UNAVAILABLE"})
    void fixedNoDataTemplatesDoNotRequireAnyDomainLookup(String template) {
        var kind=Template.valueOf(template);service.conclude(12L,request(kind,Disposition.RESET_TASK));
        assertThat(turn.getResponseJson().path("templateCode").asText()).isEqualTo(template.toLowerCase(java.util.Locale.ROOT));
        assertThat(turn.getResponseJson().findValue("count")).isNull();verifyNoInteractions(reader);
    }
    @Test void missingConditionUsesAControlledLabelWithoutCallerText() throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode body=mapper.valueToTree(request(Template.CLARIFICATION,Disposition.RESET_TASK));body.putArray("clarificationFields").add("condition");
        service.conclude(12L,mapper.treeToValue(body,Conclude.class));assertThat(turn.getResponseJson().path("text").asText()).contains("조회 조건");
    }
    @ParameterizedTest @ValueSource(strings={"UNSUPPORTED","LIMITED","UNAVAILABLE"})
    void unsupportedWorkCannotPreserveAnOlderPendingTask(String template) {
        var current=states.load(turn.getConversation()).state();var query=new SemanticQuery.ClassMembers(null,0);
        states.write(turn.getConversation(),current.contextVersion(),SemanticContextTransitions.waitForTarget(SemanticContextTransitions.begin(current,List.of(query),Scope.CURRENT),new PendingSlot(0,Slot.CLASS,0)));
        assertThatThrownBy(() -> service.conclude(12L,request(Template.valueOf(template),Disposition.KEEP_PENDING))).isInstanceOf(BusinessException.class);
    }
    @ParameterizedTest @ValueSource(strings={"generation","digest","id","fingerprint","plans","evidence"})
    void changedLegacyNoReadDocumentsCannotAcknowledgeACompletion(String change) {
        var request=request(Template.UNSUPPORTED,Disposition.RESET_TASK);service.conclude(12L,request);
        var proof=turn.getEvidenceJson().deepCopy();var answer=turn.getResponseJson().deepCopy();
        var task=states.load(turn.getConversation()).state().taskId();var plan=java.util.UUID.randomUUID();
        var result=new Result("students.active_count",new SemanticQuery.ActiveCount(true),"active_students",List.of(),new Count(3),scope,Instant.now(),true);
        var evidence=new Evidence("injected",plan,"injected",0,result);
        var store=new SemanticEvidenceStore();
        store.write(turn,new Document(2,change.equals("generation")?2:1,change.equals("digest")?"0".repeat(64):proof.path("tokenDigest").asText(),task,turn.getConversation().getContextVersion(),
                "no_read:legacy",change.equals("plans")?List.of(plan):List.of(),change.equals("evidence")?List.of(evidence):List.of(),
                change.equals("id")?"other":request.completionId(),change.equals("fingerprint")?"0".repeat(64):proof.path("completionFingerprint").asText(),List.of()));
        var stored=turn.getEvidenceJson().deepCopy();
        assertThatThrownBy(() -> service.conclude(12L,request)).isInstanceOf(BusinessException.class);
        assertThat(turn.getEvidenceJson()).isEqualTo(stored);assertThat(turn.getResponseJson()).isEqualTo(answer);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unverified_plan", "not_completed", "other_draft", "wrong_population", "revoked_role", "role_changed"})
    void cancellationCannotDiscardAnUnverifiedOrInaccessibleAnnouncementDraft(String fault) {
        var conversation = turn.getConversation();
        var current = states.load(conversation).state();
        var draft = new SemanticQuery.AnnouncementDraft("휴강", "내일 쉽니다");
        var draftInPlan = fault.equals("other_draft") ? new SemanticQuery.AnnouncementDraft("다른 공지", "다른 내용") : draft;
        var actor = fault.equals("revoked_role") ? new AccessScope(7L, 41L, "INSTRUCTOR", List.of(), List.of(), true) : scope;
        var currentRole = fault.equals("role_changed") ? new AccessScope(7L, 41L, "MANAGER", List.of(), List.of(), true) : actor;
        when(policy.current(41L)).thenReturn(currentRole);
        var plan = new ResolvedPlan(java.util.UUID.randomUUID(), 0, draftInPlan, List.of(),
                fault.equals("wrong_population") ? "announcement_audience" : "announcement_draft", actor.stamp());
        var completed = new SemanticConversationState(2, current.contextVersion(),
                fault.equals("not_completed") ? Phase.READY : Phase.COMPLETED,
                java.util.UUID.randomUUID(), List.of(draft), List.of(), List.of(), null, null,
                List.of(plan), fault.equals("unverified_plan") ? List.of() : List.of(plan), ReferenceTask.empty(), Scope.CURRENT);
        states.write(conversation, current.contextVersion(), completed);
        var before = conversation.getContextJson().deepCopy();

        assertThatThrownBy(() -> service.conclude(12L, request(Template.DRAFT_CANCELLED, Disposition.RESET_TASK)))
                .isInstanceOf(BusinessException.class);
        assertThat(conversation.getContextJson()).isEqualTo(before);
        assertThat(turn.getResponseJson()).isNull();
        verifyNoInteractions(reader);
    }
}
