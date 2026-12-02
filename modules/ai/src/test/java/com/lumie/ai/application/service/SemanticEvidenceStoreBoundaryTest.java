package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.common.exception.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SemanticEvidenceStoreBoundaryTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final SemanticEvidenceStore store=new SemanticEvidenceStore();
    private ChatbotTurn completed() {
        var now=Instant.now();var conversation=new ChatbotConversation(41L,"fixture",now.plusSeconds(3600));
        var turn=new ChatbotTurn(conversation,41L,"fixture","hash","question",null,now.plusSeconds(45));
        turn.claim(now,now.plusSeconds(15));turn.complete(mapper.createObjectNode().put("semanticVersion",2).put("templateCode","unavailable").put("text","stored"),now);
        return turn;
    }
    private Document document(String prepared,List<UUID> plans,List<Evidence> evidence) {
        return new Document(2,1,"0".repeat(64),UUID.randomUUID(),0,prepared,plans,evidence,"completion","1".repeat(64),List.of());
    }
    @Test void nullAndJsonNullSupplyNeitherAttemptNorOutputAuthority() {
        var turn=completed();assertThat(store.load(turn)).isEmpty();assertThat(store.loadOutput(turn)).isEmpty();
        turn.replaceEvidence(NullNode.instance);assertThat(store.load(turn)).isEmpty();assertThat(store.loadOutput(turn)).isEmpty();
    }
    @Test void finalAuthorizationCannotBeReinterpretedAsAnAttemptDocument() {
        var turn=completed();store.write(turn,document("no_read:verified",List.of(),List.of()));store.compactCompleted(turn);
        assertThat(store.load(turn)).isEmpty();assertThat(store.loadOutput(turn)).isPresent();
    }
    @ParameterizedTest @ValueSource(strings={"null_fingerprint","blank_fingerprint","no_read_with_plan"})
    void missingOrContradictoryPreparationCannotAcquireFinalAuthority(String invalid) {
        var turn=completed();var before=turn.getResponseJson().deepCopy();var finished=turn.getFinishedAt();
        var document=document(invalid.equals("null_fingerprint")?null:invalid.equals("blank_fingerprint")?"":"no_read:verified",
                invalid.equals("no_read_with_plan")?List.of(UUID.randomUUID()):List.of(),List.of());
        store.write(turn,document);
        assertThatThrownBy(() -> store.complete(turn,document,invalid.equals("no_read_with_plan")?CompletionKind.NO_READ:CompletionKind.READ,before,finished))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> store.compactCompleted(turn)).isInstanceOf(BusinessException.class);
        assertThat(turn.getResponseJson()).isEqualTo(before);assertThat(turn.getFinishedAt()).isEqualTo(finished);
        assertThat(turn.getEvidenceJson().path("documentType").asText()).isNotEqualTo("output_authorization");
    }
    @ParameterizedTest @ValueSource(strings={"{}","[]","{\"semanticVersion\":3}","{\"documentType\":\"output_authorization\",\"semanticVersion\":99}"})
    void malformedProofNeverGetsCompactedIntoAValidSnapshot(String json) throws Exception {
        var turn=completed();turn.replaceEvidence(mapper.readTree(json));
        assertThatThrownBy(() -> store.compactCompleted(turn)).isInstanceOf(BusinessException.class);
    }
    private record Projection(SemanticQuery source,SemanticQuery expected,Values values,com.lumie.ai.application.dto.response.SemanticConversationState.Kind kind) {}
    static java.util.stream.Stream<Projection> projections() {
        var target=new SemanticQuery.Target("sensitive-lookup",false);var student=new SemanticQuery.StudentTarget("sensitive-lookup",false,"class-qualifier");
        var studentProof=new SemanticQuery.StudentTarget(null,true,"class-qualifier");
        var studentKind=com.lumie.ai.application.dto.response.SemanticConversationState.Kind.STUDENT;
        var classKind=com.lumie.ai.application.dto.response.SemanticConversationState.Kind.CLASS;
        var examKind=com.lumie.ai.application.dto.response.SemanticConversationState.Kind.EXAM;
        var assignmentKind=com.lumie.ai.application.dto.response.SemanticConversationState.Kind.ASSIGNMENT;
        var identity=new Identified("sensitive-name","fixture",List.of("sensitive-detail"));
        var rows=new Students(List.of(),0,3,3,50,false,false);
        return java.util.stream.Stream.of(
            new Projection(new SemanticQuery.ActiveCount(true),new SemanticQuery.ActiveCount(true),new Count(3),null),
            new Projection(new SemanticQuery.ActiveList(true,3),new SemanticQuery.ActiveList(true,0),rows,null),
            new Projection(new SemanticQuery.ClassMembers(target,3),new SemanticQuery.ClassMembers(null,0),rows,classKind),
            new Projection(new SemanticQuery.DistinctStudents(List.of(target)),new SemanticQuery.DistinctStudents(List.of()),new Count(3),classKind),
            new Projection(new SemanticQuery.FindStudent(student),new SemanticQuery.FindStudent(studentProof),identity,studentKind),
            new Projection(new SemanticQuery.FindStudent(null),new SemanticQuery.FindStudent(null),identity,studentKind),
            new Projection(new SemanticQuery.StudentScores(student,target,3),new SemanticQuery.StudentScores(studentProof,null,0),new StudentScores(111L,"sensitive-name",List.of(),0,false,false),studentKind),
            new Projection(new SemanticQuery.StudentScores(null,null,0),new SemanticQuery.StudentScores(null,null,0),new StudentScores(111L,"sensitive-name",List.of(),0,false,false),studentKind),
            new Projection(new SemanticQuery.FindExam(target),new SemanticQuery.FindExam(null),identity,examKind),
            new Projection(new SemanticQuery.ExamStatistics(target,List.of(target),new SemanticQuery.ScorePredicate("lt",80)),new SemanticQuery.ExamStatistics(null,List.of(),null),new ExamStats(0,null,List.of()),examKind),
            new Projection(new SemanticQuery.FindAssignment(target),new SemanticQuery.FindAssignment(null),identity,assignmentKind),
            new Projection(new SemanticQuery.SubmissionStatistics(target,true),new SemanticQuery.SubmissionStatistics(null,null),new SubmissionStats(0,0,null,List.of()),assignmentKind),
            new Projection(new SemanticQuery.QnaCategory("sensitive-name"),new SemanticQuery.QnaCategory(null),
                    new ContentPolicy(ContentPolicyCode.LEGACY_LABEL),null),
            new Projection(new SemanticQuery.AnnouncementDraft("sensitive-name","sensitive-detail"),new SemanticQuery.AnnouncementDraft(null,null),
                    new ContentText("sensitive-name",List.of("sensitive-detail"),false),null),
            new Projection(new SemanticQuery.AnnouncementAudience(target),new SemanticQuery.AnnouncementAudience(null),
                    new ContentAudience("TARGETED",0),com.lumie.ai.application.dto.response.SemanticConversationState.Kind.ANNOUNCEMENT));
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("projections")
    void proofQueriesRemoveLookupDataButRetainRequiredPermissionQualifiers(Projection example) {
        var turn=completed();var id=UUID.randomUUID();
        var slot=example.kind()==null?com.lumie.ai.application.dto.response.SemanticConversationState.Slot.STUDENT:switch(example.kind()) {
            case STUDENT -> com.lumie.ai.application.dto.response.SemanticConversationState.Slot.STUDENT;
            case CLASS -> com.lumie.ai.application.dto.response.SemanticConversationState.Slot.CLASS;
            case EXAM -> com.lumie.ai.application.dto.response.SemanticConversationState.Slot.EXAM;
            case ASSIGNMENT -> com.lumie.ai.application.dto.response.SemanticConversationState.Slot.ASSIGNMENT;
            case ANNOUNCEMENT -> com.lumie.ai.application.dto.response.SemanticConversationState.Slot.ANNOUNCEMENT;
            case QNA -> com.lumie.ai.application.dto.response.SemanticConversationState.Slot.QNA;
            case GRADING_JOB -> com.lumie.ai.application.dto.response.SemanticConversationState.Slot.GRADING_JOB;
            case REPORT_JOB -> com.lumie.ai.application.dto.response.SemanticConversationState.Slot.REPORT_JOB;
        };
        var resources=example.kind()==null?List.<com.lumie.ai.application.dto.response.SemanticConversationState.Binding>of():List.of(
            new com.lumie.ai.application.dto.response.SemanticConversationState.Binding(new com.lumie.ai.application.dto.response.SemanticConversationState.PendingSlot(0,
                slot,0),
                new com.lumie.ai.application.dto.response.SemanticConversationState.Resource(example.kind(),111,"sensitive-name",List.of("sensitive-detail"))));
        var result=new Result(example.source().metric(),example.source(),"fixture-population",resources,example.values(),new AccessScope(7,41,"OWNER",List.of(),List.of(),true),Instant.now(),true);
        var doc=document("verified-preparation",List.of(id),List.of(new Evidence("evidence",id,"sensitive-lookup-id",0,result)));
        store.write(turn,doc);store.compactCompleted(turn);
        var proof=store.loadOutput(turn).orElseThrow();assertThat(proof.scopes().getFirst().query()).isEqualTo(example.expected());
        assertThat(turn.getEvidenceJson().toString()).doesNotContain("sensitive-lookup","sensitive-name","sensitive-detail","sensitive-lookup-id");
        assertThat(turn.getEvidenceJson().findValue("values")).isNull();assertThat(turn.getAttemptToken()).isNull();
        assertThat(store.load(turn)).isEmpty();
    }

    @ParameterizedTest @ValueSource(strings={"read_as_no_read","no_read_as_read"})
    void completionKindCannotContradictThePreparationEnvelope(String mismatch) {
        var turn=completed();var doc=document(mismatch.equals("read_as_no_read")?"verified-read":"no_read:verified",List.of(),List.of());
        var kind=mismatch.equals("read_as_no_read")?CompletionKind.NO_READ:CompletionKind.READ;
        assertThatThrownBy(() -> store.complete(turn,doc,kind,turn.getResponseJson(),turn.getFinishedAt())).isInstanceOf(BusinessException.class);
    }
    @Test void nullQueryInOldEvidenceProducesControlledFailureWithoutNewAuthority() {
        var turn=completed();var id=UUID.randomUUID();var result=new Result("students.active_count",null,"active_students",List.of(),new Count(3),
                new AccessScope(7,41,"OWNER",List.of(),List.of(),true),Instant.now(),true);
        store.write(turn,document("verified-read",List.of(id),List.of(new Evidence("fixture",id,"lookup",0,result))));
        assertThatThrownBy(() -> store.compactCompleted(turn)).isInstanceOf(BusinessException.class);
        assertThat(turn.getEvidenceJson().path("documentType").asText()).isNotEqualTo("output_authorization");
    }

    @ParameterizedTest @ValueSource(strings={"evidence","notice"})
    void noReadCannotHideReadFactsOrCandidateNoticesEvenWithoutPlanIds(String payload) {
        var turn=completed();var query=new SemanticQuery.ActiveCount(true);var id=UUID.randomUUID();
        var scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
        var result=new Result(query.metric(),query,"active_students",List.of(),new Count(3),scope,Instant.now(),true);
        var doc=new Document(2,1,"0".repeat(64),UUID.randomUUID(),0,"no_read:verified",List.of(),
                payload.equals("evidence")?List.of(new Evidence("fact",id,"lookup",0,result)):List.of(),
                "completion","1".repeat(64),payload.equals("notice")?List.of(new Notice(0,Resolution.LIMITED,null,List.of(),scope,query)):List.of());
        store.write(turn,doc);var before=turn.getEvidenceJson().deepCopy();var response=turn.getResponseJson().deepCopy();var finished=turn.getFinishedAt();
        assertThatThrownBy(() -> store.complete(turn,doc,CompletionKind.NO_READ,response,finished)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> store.compactCompleted(turn)).isInstanceOf(BusinessException.class);
        assertThat(turn.getEvidenceJson()).isEqualTo(before);assertThat(turn.getResponseJson()).isEqualTo(response);
        assertThat(turn.getFinishedAt()).isEqualTo(finished);
    }

    @Test void anOldNonIdentityStudentResultCannotGainVerifiedDisclosureProvenance() {
        var turn=completed();var query=new SemanticQuery.FindStudent(null);var id=UUID.randomUUID();
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(),List.of(111L),true);
        var result=new Result(query.metric(),query,"student_identity",List.of(),new Count(3),scope,Instant.now(),true);
        store.write(turn,document("verified-read",List.of(id),List.of(new Evidence("old-fact",id,"lookup",0,result))));
        store.compactCompleted(turn);
        assertThat(store.loadOutput(turn).orElseThrow().scopes().getFirst().disclosureVersion()).isEqualTo(1);
        var policy=org.mockito.Mockito.mock(SemanticAuthorizationService.class);
        org.mockito.Mockito.when(policy.current(41L)).thenReturn(scope);
        var service=new SemanticExecutionService(org.mockito.Mockito.mock(com.lumie.ai.application.port.out.SemanticTurnPersistencePort.class),
                new SemanticStateStore(),store,policy,SemanticReaderTestFixtures.lookup(), mapper, new SemanticReadTransactions());
        assertThat(service.canView(turn,41L)).isFalse();
        assertThat(turn.getEvidenceJson().findValue("values")).isNull();
    }

}
