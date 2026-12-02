package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.lumie.ai.adapter.out.academy.*;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamService;
import com.lumie.student.api.StudentService;
import com.lumie.auth.api.AuthService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SemanticInstructorReadBoundaryTest {
    private final StudentService students=mock(StudentService.class);
    private final AuthService accounts=mock(AuthService.class);
    private final ClassService classes=mock(ClassService.class);
    private final ExamService exams=mock(ExamService.class);
    private final AssignmentService assignments=mock(AssignmentService.class);
    private final SemanticReferenceResolver resolver=new SemanticReferenceResolver();
    private final SemanticClassTargets targets=new SemanticClassTargets(classes,resolver);
    private final AccessScope scope=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(42L,43L),true);
    private List<StudentService.ActiveStudentIdentity> identities(Long... ids) {
        return java.util.Arrays.stream(ids).map(id -> new StudentService.ActiveStudentIdentity(id,1000+id)).toList();
    }
    private record Case(SemanticDomainReader reader,ResolvedPlan plan) {}
    private StudentService.StudentData student(long id) { return new StudentService.StudentData(id,1000+id,"student"+id,"private-phone",true,null,null); }
    private StudentService.StudentListData rows(Long... ids) { return new StudentService.StudentListData(java.util.Arrays.stream(ids).map(this::student).toList(),ids.length,0,2); }
    private Binding ref(Slot slot,Kind kind,long id) { return new Binding(new PendingSlot(0,slot,0),new Resource(kind,id,"fixture",List.of())); }
    private Case capability(String name) {
        SemanticDomainReader reader;SemanticQuery query;List<Binding> refs;String population;
        var named=new SemanticQuery.Target("fixture",false);
        switch(name) {
            case "count" -> {reader=new SemanticActiveStudentsReader(students);query=new SemanticQuery.ActiveCount(true);refs=List.of();population="active_students";}
            case "list" -> {reader=new SemanticStudentListReader(students,accounts,2);query=new SemanticQuery.ActiveList(true,0);refs=List.of();population="active_students";}
            case "class" -> {reader=new SemanticClassReader(classes,students,accounts,targets,2);query=new SemanticQuery.ClassMembers(named,0);refs=List.of(ref(Slot.CLASS,Kind.CLASS,301));population="current_class_members";}
            case "student" -> {reader=new SemanticStudentReader(students,mock(SemanticStudentIdentityLookup.class),classes,exams,resolver,2);query=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("fixture",false,null),named,0);refs=List.of(ref(Slot.STUDENT,Kind.STUDENT,42),ref(Slot.EXAM,Kind.EXAM,501));population="student_exam_results";}
            case "exam" -> {reader=new SemanticExamReader(exams,classes,targets,resolver);query=new SemanticQuery.ExamStatistics(named,List.of(named),new SemanticQuery.ScorePredicate("lt",80));refs=List.of(ref(Slot.EXAM,Kind.EXAM,501),ref(Slot.CLASS_SCOPE,Kind.CLASS,301));population="official_exam_results";}
            case "assignment" -> {reader=new SemanticAssignmentReader(assignments,students,resolver);query=new SemanticQuery.SubmissionStatistics(named,true);refs=List.of(ref(Slot.ASSIGNMENT,Kind.ASSIGNMENT,601));population="assignment_recipients";}
            default -> throw new IllegalArgumentException("Unknown fixture");
        }
        return new Case(reader,new ResolvedPlan(UUID.randomUUID(),0,query,refs,population,scope.stamp()));
    }
    @BeforeEach void setup() {
        TenantContextHolder.setTenant("instructor-a");TenantContextHolder.setTenantId(7L);
        when(classes.getAssistantClass("instructor-a",301L)).thenReturn(Optional.of(new ClassService.ClassData(301L,"class",7L,403L,null,null)));
        when(classes.getAssistantCurrentCohort("instructor-a",List.of(301L),scope.studentIds())).thenReturn(new ClassService.CurrentStudentCohort(List.of(42L),1));
        when(students.findActiveAssistantIdentity(42L)).thenReturn(Optional.of(new StudentService.ActiveStudentIdentity(42L,1042L)));
        when(students.getStudentsByIds("instructor-a",List.of(42L))).thenReturn(rows(42L));
        when(students.findAccountLinksByStudentIds(List.of(42L))).thenReturn(List.of(new StudentService.StudentAccountLink(42L,1042L)));
        when(accounts.getUserDisplayNames(List.of(1042L))).thenReturn(java.util.Map.of(1042L,"student42"));
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        when(students.findActiveAssistantIdentitiesByStudentIds(List.of(42L,43L))).thenReturn(identities(42L,43L));
        when(exams.getAssistantExam("instructor-a",501L,scope.studentIds())).thenReturn(Optional.of(new ExamService.AssistantExamDescriptor(501L,"exam","GRADED",null)));
        when(exams.getAssistantStudentHistory("instructor-a",42L,501L,0,2)).thenReturn(new ExamService.AssistantScoreHistory(List.of(new ExamService.AssistantHistoryScore(42L,501L,"exam",60,2,true,"GRADED",null)),1,0,2,false));
        when(exams.summarizeAssistantExam("instructor-a",501L,List.of(42L),80)).thenReturn(aggregate(42));
        when(assignments.getAssistantAssignment("instructor-a",601L,scope.classIds(),scope.studentIds())).thenReturn(Optional.of(new AssignmentService.AssistantAssignmentDescriptor(601L,"assignment",List.of(301L),null,null)));
        when(assignments.getAssistantSubmissionSummary("instructor-a",601L,scope.studentIds())).thenReturn(new AssignmentService.AssistantSubmissionSummary(1,0,0.0,List.of(42L),List.of(42L)));
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    private ExamService.AssistantExamAggregate aggregate(long subject) {
        return new ExamService.AssistantExamAggregate(501L,1,60.0,List.of(new ExamService.AssistantScoreBand("official",1,100)),List.of(subject),"2026-11-27T00:00:00Z");
    }
    @ParameterizedTest @ValueSource(strings={"count","list","class","student","exam","assignment"})
    void instructorFactsUseTheCurrentPermittedPopulationAndKeepQueryRestrictions(String name) {
        var example=capability(name);var result=example.reader().read(example.plan(),scope);
        assertThat(scope.covers(result.authorization())).isTrue();assertThat(result.authorization().role()).isEqualTo("INSTRUCTOR");
        assertThat(example.reader().render(result)).doesNotContain("private-phone");
        switch(name) {
            case "count" -> {assertThat(((Count)result.values()).count()).isEqualTo(2);verifyNoInteractions(students,classes,exams,assignments);}
            case "list" -> {assertThat(((Students)result.values()).students()).extracting(StudentRow::id).containsExactly(42L,43L);verify(students).findActiveAssistantIdentitiesByStudentIds(scope.studentIds());verify(students,never()).pageActiveAssistantIdentities(anyInt(),anyInt());}
            case "class" -> {assertThat(result.authorization().studentIds()).containsExactly(42L);verify(classes).getAssistantCurrentCohort("instructor-a",List.of(301L),scope.studentIds());verify(students).findAccountLinksByStudentIds(List.of(42L));}
            case "student" -> {assertThat(((StudentScores)result.values()).studentId()).isEqualTo(42L);verify(exams).getAssistantStudentHistory("instructor-a",42L,501L,0,2);}
            case "exam" -> {assertThat(((ExamStats)result.values()).averageScore()).isEqualTo(60.0);verify(exams).summarizeAssistantExam("instructor-a",501L,List.of(42L),80);}
            case "assignment" -> {assertThat(((SubmissionStats)result.values()).recipientCount()).isEqualTo(1);verify(assignments).getAssistantSubmissionSummary("instructor-a",601L,scope.studentIds());verify(students).getStudentsByIds("instructor-a",List.of(42L));}
            default -> throw new IllegalArgumentException("Unknown fixture");
        }
    }
    @ParameterizedTest @ValueSource(strings={"list","class"})
    void rosterFetchCannotReplaceARequestedStudentWithAnotherSubject(String name) {
        var example=capability(name);
        if (name.equals("list")) {
            when(students.findActiveAssistantIdentitiesByStudentIds(scope.studentIds())).thenReturn(identities(42L,99L));
        } else {
            when(students.findAccountLinksByStudentIds(List.of(42L))).thenReturn(List.of(new StudentService.StudentAccountLink(99L,1099L)));
        }
        assertThatThrownBy(() -> example.reader().read(example.plan(),scope)).isInstanceOf(BusinessException.class);
    }
    @Test void examResultsCannotBorrowAnotherPermittedStudentOutsideTheRequestedClass() {
        var example=capability("exam");when(exams.summarizeAssistantExam("instructor-a",501L,List.of(42L),80)).thenReturn(aggregate(43));
        assertThatThrownBy(() -> example.reader().read(example.plan(),scope)).isInstanceOf(BusinessException.class);
    }
    @Test void assignmentRecipientsOutsideCurrentStudentScopeStopBeforeRosterFetch() {
        var example=capability("assignment");when(assignments.getAssistantSubmissionSummary("instructor-a",601L,scope.studentIds())).thenReturn(new AssignmentService.AssistantSubmissionSummary(1,0,0.0,List.of(99L),List.of(99L)));
        assertThatThrownBy(() -> example.reader().read(example.plan(),scope)).isInstanceOf(BusinessException.class);verifyNoInteractions(students);
    }
    @Test void scoreHistoryCannotReplaceThePreparedExamEvenForTheSameStudent() {
        var example=capability("student");when(exams.getAssistantStudentHistory("instructor-a",42L,501L,0,2)).thenReturn(new ExamService.AssistantScoreHistory(List.of(new ExamService.AssistantHistoryScore(42L,502L,"other-exam",60,2,true,"GRADED",null)),1,0,2,false));
        assertThatThrownBy(() -> example.reader().read(example.plan(),scope)).isInstanceOf(BusinessException.class);
    }
}
