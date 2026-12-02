package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lumie.ai.adapter.out.academy.SemanticStudentIdentityLookup;
import com.lumie.ai.adapter.out.academy.SemanticStudentReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.classroom.api.ClassService;
import com.lumie.exam.api.ExamService;
import com.lumie.student.api.StudentService;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SemanticStudentDisclosureTest {
    private final StudentService students=mock(StudentService.class);
    private final ClassService classes=mock(ClassService.class);
    private final SemanticStudentReader reader=new SemanticStudentReader(students,mock(SemanticStudentIdentityLookup.class),classes,mock(ExamService.class),new SemanticReferenceResolver(),50);
    private final AccessScope before=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(111L),true);
    private final AccessScope after=new AccessScope(7,41,"INSTRUCTOR",List.of(302L),List.of(111L),true);
    private final SemanticQuery query=new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget("김민준",false,null));
    @BeforeEach void setup() {
        TenantContextHolder.setTenant("synthetic-a");TenantContextHolder.setTenantId(7L);
        when(students.findActiveAssistantIdentity(111L)).thenReturn(Optional.of(new StudentService.ActiveStudentIdentity(111L,1111L)));
        when(classes.getEnrolledClassesForStudents("synthetic-a",List.of(111L))).thenReturn(List.of(
                new ClassService.EnrolledClassData(301L,"A반",111L),new ClassService.EnrolledClassData(302L,"B반",111L)));
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    private Material prepared() {
        // Stored class details from turns created before class-qualified identity lookup.
        var slot=new PendingSlot(0,Slot.STUDENT,0);
        return Material.ready("student_identity",List.of(new Binding(slot,
                new Resource(Kind.STUDENT,111,"김민준",List.of("A반"),List.of(301L)))));
    }
    @Test void displayedClassIsAnAuthorizationDependencyEvenWhenTheStudentRemainsVisible() {
        var material=prepared();var plan=new ResolvedPlan(UUID.randomUUID(),0,query,material.resources(),material.population(),before.stamp());
        var result=reader.read(plan,before);
        assertThat(((Identified)result.values()).details()).containsExactly("A반");
        assertThat(result.authorization().classIds()).containsExactly(301L);
        assertThat(after.covers(result.authorization())).isFalse();
        assertThat(reader.authorize(plan,after)).isFalse();
    }
    @Test void oldClassLabelsCannotBeReusedAsHintsAfterAssignmentChanges() {
        var student=prepared().resources().getFirst();
        assertThat(reader.authorizeTarget(query,student,before)).isTrue();
        assertThat(reader.authorizeTarget(query,student,after)).isFalse();
        var hint=reader.projectModelTarget(query,student,after).orElseThrow();
        assertThat(hint.name()).isEqualTo("김민준");assertThat(hint.disambiguators()).isEmpty();
    }
    @Test void oldCompactIdentityProofWithoutDisclosureProvenanceCannotAuthorizeTeacherHistory() {
        var mapper=new ObjectMapper().findAndRegisterModules();
        var scope=new OutputScope(query,"student_identity",List.of(new CanonicalReference(Kind.STUDENT,111)),
                new AccessScope(7,41,"INSTRUCTOR",List.of(),List.of(111L),true),Instant.now(),true);
        ObjectNode proof=mapper.valueToTree(new OutputDocument(2,"output_authorization",1,"0".repeat(64),CompletionKind.READ,"fixture-complete","1".repeat(64),List.of(scope),List.of()));
        ((ObjectNode)proof.path("scopes").get(0)).remove("disclosureVersion");
        var conversation=new AcademyAssistantConversation(41L,"fixture",Instant.now().plusSeconds(3600));
        var turn=new AcademyAssistantTurn(conversation,41L,"fixture","fixture","학생 조회",null,Instant.now().plusSeconds(45));
        turn.completeWithAuthorization(mapper.createObjectNode().put("text","김민준 · A반"),proof,Instant.now());
        var policy=mock(SemanticAuthorizationService.class);when(policy.current(41L)).thenReturn(after);
        var service=new SemanticExecutionService(mock(SemanticTurnPersistencePort.class),new SemanticStateStore(mapper),new SemanticEvidenceStore(mapper),policy,List.of(reader),mapper);
        assertThat(service.canView(turn,41L)).isFalse();
        when(policy.current(41L)).thenReturn(new AccessScope(7,41,"OWNER",List.of(),List.of(),true));
        assertThat(service.canView(turn,41L)).isTrue();
    }

    @Test void compactingAnOldIdentityPayloadDoesNotInventVerifiedClassAuthority() {
        var mapper=new ObjectMapper().findAndRegisterModules();var store=new SemanticEvidenceStore(mapper);
        var binding=new Binding(new PendingSlot(0,Slot.STUDENT,0),new Resource(Kind.STUDENT,111,"김민준",List.of("A반")));
        var previous=new AccessScope(7,41,"INSTRUCTOR",List.of(),List.of(111L),true);var now=Instant.now();var plan=UUID.randomUUID();
        var result=new Result(query.metric(),query,"student_identity",List.of(binding),new Identified("김민준","STUDENT",List.of("A반")),previous,now,true);
        var document=new Document(2,1,"0".repeat(64),UUID.randomUUID(),0,"fixture-read",List.of(plan),
                List.of(new Evidence("fixture-evidence",plan,"fixture-lookup",0,result)),"fixture-complete","1".repeat(64),List.of());
        var conversation=new AcademyAssistantConversation(41L,"fixture",now.plusSeconds(3600));
        var turn=new AcademyAssistantTurn(conversation,41L,"fixture","fixture","학생 조회",null,now.plusSeconds(45));
        store.write(turn,document);var answer=mapper.createObjectNode().put("text","김민준 · A반");
        turn.completeWithAuthorization(answer,turn.getEvidenceJson(),now);store.compactCompleted(turn);
        assertThat(turn.getEvidenceJson().path("scopes").get(0).path("disclosureVersion").asInt()).isEqualTo(1);
        assertThat(turn.getResponseJson()).isEqualTo(answer);assertThat(turn.getEvidenceJson().findValue("values")).isNull();
    }

    @Test void classMetadataNeedsCanonicalPositiveDistinctIds() {
        assertThatThrownBy(() -> new Resource(Kind.STUDENT,111,"김민준",List.of("A반"),List.of(0L))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Resource(Kind.STUDENT,111,"김민준",List.of("A반"),List.of(301L,301L))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void malformedOldStudentValuesAreHiddenBothBeforeAndAfterCompaction() {
        var mapper=new ObjectMapper().findAndRegisterModules();var store=new SemanticEvidenceStore(mapper);
        var material=prepared();var plan=UUID.randomUUID();var now=Instant.now();
        var malformed=new Result(query.metric(),query,"student_identity",material.resources(),new Count(1),before,now,true);
        var doc=new Document(2,1,"0".repeat(64),UUID.randomUUID(),0,"fixture-read",List.of(plan),
                List.of(new Evidence("old-evidence",plan,"old-lookup",0,malformed)),"old-completion","1".repeat(64),List.of());
        var conversation=new AcademyAssistantConversation(41L,"fixture",now.plusSeconds(3600));
        var turn=new AcademyAssistantTurn(conversation,41L,"fixture","fixture","학생 조회",null,now.plusSeconds(45));
        var answer=mapper.createObjectNode().put("text","stored student response");
        turn.complete(answer,now);store.write(turn,doc);
        var policy=mock(SemanticAuthorizationService.class);when(policy.current(41L)).thenReturn(before);
        var service=new SemanticExecutionService(mock(SemanticTurnPersistencePort.class),new SemanticStateStore(mapper),store,policy,List.of(reader),mapper);
        assertThat(service.canView(turn,41L)).isFalse();
        store.compactCompleted(turn);
        assertThat(service.canView(turn,41L)).isFalse();
        assertThat(turn.getResponseJson()).isEqualTo(answer);assertThat(turn.getFinishedAt()).isEqualTo(now);
    }

    @Test void aMissingScopeCannotVerifyStudentDisclosureEvenWhenThereAreNoClassLabels() {
        var result=new Result(query.metric(),query,"student_identity",List.of(),new Identified("student","STUDENT",List.of()),null,Instant.now(),true);
        assertThat(result.hasVerifiedStudentDisclosure()).isFalse();
    }
    @Test void legacyClassLabelsWithoutCanonicalProvenanceCannotBeReusedAsTeacherHints() {
        var old=new Binding(new PendingSlot(0,Slot.STUDENT,0),new Resource(Kind.STUDENT,111,"김민준",List.of("unproven-old-class")));
        assertThat(reader.authorizeTarget(query,old,before)).isFalse();
        var hint=reader.projectModelTarget(query,old,before).orElseThrow();
        assertThat(hint.name()).isEqualTo("김민준");assertThat(hint.disambiguators()).isEmpty();
        assertThat(reader.authorize(new ResolvedPlan(UUID.randomUUID(),0,query,List.of(old),"student_identity",before.stamp()),before)).isFalse();
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(strings={"OWNER","INSTRUCTOR"})
    void studentVisibilityDoesNotGrantAnUnassignedClassQualifier(String role) {
        var requested=new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget("김민준",false,"B반"));
        var scope=role.equals("OWNER")?new AccessScope(7,41,"OWNER",List.of(),List.of(),true):before;
        assertThat(reader.authorizeReference(requested,new CanonicalReference(Kind.STUDENT,111),scope)).isEqualTo(role.equals("OWNER"));
        verify(students).findActiveAssistantIdentity(111L);
        verify(classes).getEnrolledClassesForStudents("synthetic-a",List.of(111L));
    }
    @Test void sharedStudentRedactionRemainsAvailableInTheTypedClaimProjection() {
        var mapper=new ObjectMapper().findAndRegisterModules();var states=new SemanticStateStore(mapper);
        var material=prepared();
        var conversation=new AcademyAssistantConversation(41L,"projection",Instant.now().plusSeconds(3600));
        org.springframework.test.util.ReflectionTestUtils.setField(conversation,"id",3L);
        var state=SemanticContextTransitions.begin(states.load(conversation).state(),List.of(query));
        var plan=new ResolvedPlan(UUID.randomUUID(),0,query,material.resources(),material.population(),before.stamp());
        states.write(conversation,0,SemanticContextTransitions.resolved(state,List.of(plan)));
        var turn=new AcademyAssistantTurn(conversation,41L,"projection-turn","hash","조회",null,Instant.now().plusSeconds(120));
        org.springframework.test.util.ReflectionTestUtils.setField(turn,"id",12L);
        var token=turn.claim(Instant.now(),Instant.now().plusSeconds(60));
        var persistence=mock(SemanticTurnPersistencePort.class);var policy=mock(SemanticAuthorizationService.class);
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation));when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(policy.current(41L)).thenReturn(after);
        var service=new SemanticExecutionService(persistence,states,new SemanticEvidenceStore(mapper),policy,List.of(reader),mapper);
        clearInvocations(students);
        var projection=service.claimProjection(12L,1,token);
        assertThat(projection.taskReadDisposition()).isEqualTo(TaskReadDisposition.AVAILABLE);
        assertThat(projection.context().selectedTargets().getFirst().disambiguators()).isEmpty();
        assertThat(projection.context().selectedTargets().getFirst().name()).isEqualTo("김민준");
        verify(students,times(1)).findActiveAssistantIdentity(111L);
    }

}
