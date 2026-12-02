package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.lumie.ai.adapter.out.academy.SemanticStudentIdentityLookup;
import com.lumie.ai.adapter.out.academy.SemanticStudentReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.auth.api.AuthService;
import com.lumie.student.api.StudentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.exam.api.ExamService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.exception.BusinessException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SemanticStudentReaderTest {
    private final StudentService students=mock(StudentService.class);
    private final SemanticStudentIdentityLookup identities=mock(SemanticStudentIdentityLookup.class);
    private final ClassService classes=mock(ClassService.class);
    private final ExamService exams=mock(ExamService.class);
    private final SemanticStudentReader reader=new SemanticStudentReader(students,identities,classes,exams,new SemanticReferenceResolver(),50);
    private final AccessScope owner=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    @BeforeEach void context() { TenantContextHolder.setTenant("synthetic-a");TenantContextHolder.setTenantId(7L); }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    private Binding studentRef() { return new Binding(new PendingSlot(0,Slot.STUDENT,0),new Resource(Kind.STUDENT,42,"김민준",List.of("B반"))); }
    private SemanticQuery.StudentScores scoreQuery() { return new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("김민준",false,null),new SemanticQuery.Target("E1",false),0); }
    private ResolvedPlan scorePlan() {
        when(students.findActiveAssistantIdentity(42L)).thenReturn(Optional.of(new StudentService.ActiveStudentIdentity(42L,1042L)));
        when(exams.getAssistantExam("synthetic-a",501L,null)).thenReturn(Optional.of(new ExamService.AssistantExamDescriptor(501L,"E1","GRADED",null)));
        return new ResolvedPlan(UUID.randomUUID(),0,scoreQuery(),List.of(studentRef(),new Binding(new PendingSlot(0,Slot.EXAM,0),new Resource(Kind.EXAM,501,"E1",List.of()))),"student_exam_results",owner.stamp());
    }
    @Test void duplicateNamesWithoutClassAskForClassBeforeAnyClassOrExamLookup() {
        var query=scoreQuery();
        when(identities.findExact("김민준",null)).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(
                new StudentService.AssistantStudentData(42L,"김민준",true),
                new StudentService.AssistantStudentData(43L,"김민준",true)),true));
        var found=reader.prepare(query,0,owner,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query)));
        assertThat(found.resolution()).isEqualTo(Resolution.MISSING);
        assertThat(found.slot().slot()).isEqualTo(Slot.STUDENT);
        assertThat(found.choices()).isEmpty();
        verifyNoInteractions(classes,exams);
    }

    @Test void exactNameWithoutClassPreparesScoreHistoryWithoutClassLookup() {
        var query=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("김민준",false,null),null,0);
        when(identities.findExact("김민준",null)).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(
                new StudentService.AssistantStudentData(42L,"김민준",true)),true));
        var found=reader.prepare(query,0,owner,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query)));
        assertThat(found.resolution()).isEqualTo(Resolution.READY);
        assertThat(found.resources()).extracting(binding -> binding.resource().id()).containsExactly(42L);
        verifyNoInteractions(classes,exams);
    }
    @Test void studentExistenceUsesAuthThenStudentAndDoesNotReadClasses() {
        var auth=mock(AuthService.class);
        var reader=new SemanticStudentReader(students,new SemanticStudentIdentityLookup(auth,students),
                classes,exams,new SemanticReferenceResolver(),50);
        var query=new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget("김민수",false,null));
        var student=new StudentService.ActiveStudentIdentity(43L,1043L);
        when(auth.findAccountsByDisplayName("김민수",1001))
                .thenReturn(List.of(new AuthService.NamedAccount(1043L,"김민수")));
        when(students.findActiveAssistantIdentitiesByAccountIds(List.of(1043L),null,21)).thenReturn(List.of(student));
        when(students.findActiveAssistantIdentity(43L)).thenReturn(Optional.of(student));

        var material=reader.prepare(query,0,owner,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query)));
        assertThat(material.resolution()).isEqualTo(Resolution.READY);
        var plan=new ResolvedPlan(UUID.randomUUID(),0,query,material.resources(),material.population(),owner.stamp());
        var result=reader.read(plan,owner);
        assertThat(((Identified)result.values()).name()).isEqualTo("김민수");
        assertThat(((Identified)result.values()).details()).isEmpty();
        var lookupOrder=inOrder(auth,students);
        lookupOrder.verify(auth).findAccountsByDisplayName("김민수",1001);
        lookupOrder.verify(students).findActiveAssistantIdentitiesByAccountIds(List.of(1043L),null,21);
        lookupOrder.verify(students).findActiveAssistantIdentity(43L);
        verifyNoInteractions(classes,exams);
    }

    @Test void approximateNameIsNotUsedAsAnExactMatch() {
        var query=new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget("김민",false,null));
        when(identities.findExact("김민",null)).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(),true));
        assertThat(reader.prepare(query,0,owner,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query))).resolution()).isEqualTo(Resolution.NOT_FOUND);
    }
    @Test void canonicalStudentIdAndExamIdStaySeparateAndStoredGradeIsPreserved() {
        var plan=scorePlan();
        when(exams.getAssistantStudentHistory("synthetic-a",42L,501L,0,50)).thenReturn(new ExamService.AssistantScoreHistory(List.of(
                new ExamService.AssistantHistoryScore(42L,501L,"E1",80,4,null,"GRADED",null)),1,0,50,false));
        var result=reader.read(plan,owner);
        assertThat(((StudentScores)result.values()).studentId()).isEqualTo(42L);
        assertThat(((StudentScores)result.values()).scores().getFirst().grade()).isEqualTo(4);
        assertThat(reader.render(result)).contains("김민준","E1","80점","4등급");
        verify(exams,never()).getAssistantStudentHistory("synthetic-a",1042L,501L,0,50);
    }
    @Test void wrongStudentFromTheOfficialAdapterCannotBecomeAnAnswer() {
        var plan=scorePlan();
        when(exams.getAssistantStudentHistory("synthetic-a",42L,501L,0,50)).thenReturn(new ExamService.AssistantScoreHistory(List.of(
                new ExamService.AssistantHistoryScore(43L,501L,"E1",80,4,null,"GRADED",null)),1,0,50,false));
        assertThatThrownBy(() -> reader.read(plan,owner)).isInstanceOf(BusinessException.class);
    }
    @Test void absentStudentScoresAreNotRenderedAsZeroPoints() {
        var plan=scorePlan();
        when(exams.getAssistantStudentHistory("synthetic-a",42L,501L,0,50)).thenReturn(new ExamService.AssistantScoreHistory(List.of(),0,0,50,false));
        var result=reader.read(plan,owner);
        assertThat(reader.render(result)).contains("성적 기록","없습니다").doesNotContain("0점");
    }
    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> qualifierCases() {
        return java.util.stream.Stream.of("OWNER","INSTRUCTOR").flatMap(role -> java.util.stream.Stream.of("matched","no_class","over_limit","incomplete_classes")
                .map(result -> org.junit.jupiter.params.provider.Arguments.of(role,result)));
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("qualifierCases")
    void namedStudentClassQualifierPreservesBothClassAndStudentPermissionFilters(String role,String outcome) {
        var scope=new AccessScope(7,41,role,role.equals("INSTRUCTOR")?List.of(301L):List.of(),role.equals("INSTRUCTOR")?List.of(42L,43L):List.of(),true);
        var query=new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget("김민준",false,"A반"));
        List<Long> permittedClasses=role.equals("INSTRUCTOR")?List.of(301L):null;
        List<Long> permittedStudents=role.equals("INSTRUCTOR")?List.of(42L,43L):null;
        var matched=outcome.equals("no_class")?List.<ClassService.AssistantClassMatch>of():List.of(new ClassService.AssistantClassMatch(301L,"A반",null,null));
        when(classes.findExactAssistantClasses("synthetic-a","A반",permittedClasses)).thenReturn(new ClassService.AssistantClassMatches(matched,outcome.equals("over_limit")?21:outcome.equals("incomplete_classes")?2:matched.size()));
        if (outcome.equals("matched") || outcome.equals("incomplete_classes")) {
            when(classes.getAssistantCurrentCohort("synthetic-a",List.of(301L),permittedStudents)).thenReturn(new ClassService.CurrentStudentCohort(List.of(42L),1));
            when(identities.findExact("김민준",List.of(42L))).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(new StudentService.AssistantStudentData(42L,"김민준",true)),true));
            when(classes.getEnrolledClassesForStudents("synthetic-a",List.of(42L))).thenReturn(List.of(new ClassService.EnrolledClassData(301L,"A반",42L),
                    new ClassService.EnrolledClassData(302L,"B반",42L),new ClassService.EnrolledClassData(999L,"other-student-only",43L)));
        } else if (outcome.equals("no_class")) {
            when(identities.findExact("김민준",List.of())).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(),true));
        }
        var result=reader.prepare(query,0,scope,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query)));
        verify(classes).findExactAssistantClasses("synthetic-a","A반",permittedClasses);
        if (outcome.equals("over_limit") || outcome.equals("incomplete_classes")) {
            assertThat(result.resolution()).isEqualTo(Resolution.LIMITED);verifyNoInteractions(students,identities);verifyNoMoreInteractions(classes);
        } else if (outcome.equals("no_class")) {
            assertThat(result.resolution()).isEqualTo(Resolution.NOT_FOUND);verify(identities).findExact("김민준",List.of());
            verifyNoInteractions(students);verifyNoMoreInteractions(identities,classes);
        } else {
            assertThat(result.resolution()).isEqualTo(Resolution.READY);assertThat(result.resources()).hasSize(1);
            var resource=result.resources().getFirst().resource();assertThat(resource.id()).isEqualTo(42L);
            assertThat(resource.disambiguators()).containsExactlyElementsOf(role.equals("INSTRUCTOR")?List.of("A반"):List.of("A반","B반"));
            assertThat(resource.disclosedClassIds()).containsExactlyElementsOf(role.equals("INSTRUCTOR")?List.of(301L):List.of(301L,302L));
            verify(classes).getAssistantCurrentCohort("synthetic-a",List.of(301L),permittedStudents);
            verify(classes).getEnrolledClassesForStudents("synthetic-a",List.of(42L));verify(identities).findExact("김민준",List.of(42L));
            verifyNoInteractions(students);verifyNoMoreInteractions(classes,identities);
        }
        verifyNoInteractions(exams);
    }
}
