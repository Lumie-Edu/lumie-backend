package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.lumie.ai.adapter.out.academy.*;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamService;
import com.lumie.student.api.StudentService;
import com.lumie.auth.api.AuthService;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Independent permissions oracles; no domain fact reads are permitted during proof checks. */
class SemanticCanonicalBoundaryMatrixTest {
    private record Metric(SemanticQuery query,String population,Kind kind,long id) {}
    private record Case(Metric metric,String boundary,boolean allowed) {}
    private static List<Metric> metrics() {
        return List.of(
            new Metric(new SemanticQuery.ActiveCount(true),"active_students",null,0),
            new Metric(new SemanticQuery.ActiveList(true,0),"active_students",null,0),
            new Metric(new SemanticQuery.ClassMembers(null,0),"current_class_members",Kind.CLASS,301),
            new Metric(new SemanticQuery.DistinctStudents(List.of()),"class_union",Kind.CLASS,301),
            new Metric(new SemanticQuery.FindStudent(null),"student_identity",Kind.STUDENT,111),
            new Metric(new SemanticQuery.StudentScores(null,null,0),"student_exam_results",Kind.STUDENT,111),
            new Metric(new SemanticQuery.FindExam(null),"exam_identity",Kind.EXAM,501),
            new Metric(new SemanticQuery.ExamStatistics(null,List.of(),null),"official_exam_results",Kind.EXAM,501),
            new Metric(new SemanticQuery.FindAssignment(null),"assignment_identity",Kind.ASSIGNMENT,601),
            new Metric(new SemanticQuery.SubmissionStatistics(null,null),"assignment_recipients",Kind.ASSIGNMENT,601));
    }
    static Stream<Case> cases() {
        return metrics().stream().flatMap(metric -> Stream.of(
            new Case(metric,"visible_owner",true),new Case(metric,"visible_manager",true),new Case(metric,"visible_teacher",true),new Case(metric,"wrong_population",false),
            new Case(metric,"unsupported_query",false),new Case(metric,"wrong_kind",false),
            new Case(metric,metric.kind()==null?"invalid_role":"missing_resource",false),
            new Case(metric,metric.kind()==null?"extra_reference":"revoked_resource",false)));
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    @ParameterizedTest @MethodSource("cases")
    void canonicalProofNeedsItsOwnMetricPopulationAndCurrentDomainPermission(Case example) {
        TenantContextHolder.setTenant("matrix-a");TenantContextHolder.setTenantId(7L);
        var students=mock(StudentService.class);var classes=mock(ClassService.class);
        var exams=mock(ExamService.class);var assignments=mock(AssignmentService.class);
        var resolver=new SemanticReferenceResolver();var targets=new SemanticClassTargets(classes,resolver);
        var readers=List.<SemanticDomainReader>of(new SemanticActiveStudentsReader(students),new SemanticStudentListReader(students,mock(AuthService.class),50),
            new SemanticClassReader(classes,students,mock(AuthService.class),targets,50),new SemanticStudentReader(students,mock(SemanticStudentIdentityLookup.class),classes,exams,resolver,50),
            new SemanticExamReader(exams,classes,targets,resolver),new SemanticAssignmentReader(assignments,students,resolver));
        var metric=example.metric();var reader=readers.stream().filter(r -> r.supports(metric.query())).findFirst().orElseThrow();
        when(classes.getAssistantClass("matrix-a",301L)).thenReturn(Optional.of(new ClassService.ClassData(301L,"A반",7L,403L,null,null)));
        when(students.findActiveAssistantIdentity(111L)).thenReturn(Optional.of(new StudentService.ActiveStudentIdentity(111L,1111L)));
        when(exams.getAssistantExam(eq("matrix-a"),eq(501L),any())).thenReturn(Optional.of(new ExamService.AssistantExamDescriptor(501L,"가상 시험",null,null)));
        when(assignments.getAssistantAssignment(eq("matrix-a"),eq(601L),any(),any())).thenReturn(Optional.of(new AssignmentService.AssistantAssignmentDescriptor(601L,"가상 과제",List.of(301L),null,null)));
        String role=switch(example.boundary()) {
            case "visible_owner" -> "OWNER";case "visible_manager" -> "MANAGER";case "invalid_role" -> "STUDENT";default -> "INSTRUCTOR";
        };
        var scope=new AccessScope(7,41,role,List.of(301L),List.of(111L),true);
        var refs=metric.kind()==null?List.<CanonicalReference>of():List.of(new CanonicalReference(metric.kind(),metric.id()));
        if (example.boundary().equals("missing_resource")) refs=List.of();
        if (example.boundary().equals("wrong_kind") || example.boundary().equals("extra_reference")) {
            refs=List.of(new CanonicalReference(metric.kind()==Kind.STUDENT?Kind.CLASS:Kind.STUDENT,999));
        }
        if (example.boundary().equals("revoked_resource")) {
            when(classes.getAssistantClass("matrix-a",301L)).thenReturn(Optional.empty());
            when(students.findActiveAssistantIdentity(111L)).thenReturn(Optional.empty());
            when(exams.getAssistantExam(eq("matrix-a"),eq(501L),any())).thenReturn(Optional.empty());
            when(assignments.getAssistantAssignment(eq("matrix-a"),eq(601L),any(),any())).thenReturn(Optional.empty());
        }
        SemanticQuery query=example.boundary().equals("unsupported_query")
            ?metric.query() instanceof SemanticQuery.ActiveCount?new SemanticQuery.FindExam(null):new SemanticQuery.ActiveCount(true):metric.query();
        assertThat(reader.authorizeCanonical(query,example.boundary().equals("wrong_population")?"unrelated_population":metric.population(),refs,scope))
            .as("%s / %s",metric.query().metric(),example.boundary()).isEqualTo(example.allowed());
        verify(exams,never()).summarizeAssistantExam(anyString(),anyLong(),any(),any());
        verify(exams,never()).getAssistantStudentHistory(anyString(),anyLong(),any(),anyInt(),anyInt());
        verify(assignments,never()).getAssistantSubmissionSummary(anyString(),anyLong(),any());
        verify(students,never()).countActiveStudents(anyString());
        if (example.boundary().startsWith("visible")) {
            var permitted=role.equals("INSTRUCTOR")?List.of(111L):null;
            if (metric.kind()==Kind.EXAM) verify(exams).getAssistantExam("matrix-a",501L,permitted);
            if (metric.kind()==Kind.ASSIGNMENT) verify(assignments).getAssistantAssignment("matrix-a",601L,
                    role.equals("INSTRUCTOR")?List.of(301L):null,permitted);
        }
    }
    private record ClassCase(String role,List<Long> assigned,Long tenant,boolean found,boolean allowed) {}
    static Stream<ClassCase> classCases() {
        return Stream.of(new ClassCase("OWNER",List.of(),7L,true,true),new ClassCase("MANAGER",List.of(),7L,true,true),
            new ClassCase("INSTRUCTOR",List.of(301L),7L,true,true),new ClassCase("INSTRUCTOR",List.of(),7L,true,false),
            new ClassCase("STUDENT",List.of(301L),7L,true,false),new ClassCase("OWNER",List.of(),8L,true,false),
            new ClassCase("INSTRUCTOR",List.of(301L),8L,true,false),new ClassCase("OWNER",List.of(),7L,false,false));
    }
    @ParameterizedTest @MethodSource("classCases")
    void classAuthorityRequiresBothCurrentAssignmentAndTenantIdentity(ClassCase example) {
        TenantContextHolder.setTenant("matrix-a");TenantContextHolder.setTenantId(7L);var classes=mock(ClassService.class);
        when(classes.getAssistantClass("matrix-a",301L)).thenReturn(example.found()?Optional.of(new ClassService.ClassData(301L,"A반",example.tenant(),403L,null,null)):Optional.empty());
        var target=new SemanticClassTargets(classes,new SemanticReferenceResolver());
        assertThat(target.authorizeClassId(301,new AccessScope(7,41,example.role(),example.assigned(),List.of(),true))).isEqualTo(example.allowed());
        if (example.role().equals("STUDENT") || example.role().equals("INSTRUCTOR") && example.assigned().isEmpty()) verifyNoInteractions(classes);
    }
    static Stream<String> wrongIdentityReaders() { return Stream.of("class","student","exam","assignment"); }
    @ParameterizedTest @MethodSource("wrongIdentityReaders")
    void aDomainLookupReturningAnotherCanonicalIdCannotAuthorizeTheRequestedObject(String kind) {
        TenantContextHolder.setTenant("matrix-a");TenantContextHolder.setTenantId(7L);
        var students=mock(StudentService.class);var classes=mock(ClassService.class);var exams=mock(ExamService.class);var assignments=mock(AssignmentService.class);
        var resolver=new SemanticReferenceResolver();var scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
        boolean allowed=switch(kind) {
            case "class" -> {
                when(classes.getAssistantClass("matrix-a",301L)).thenReturn(Optional.of(new ClassService.ClassData(999L,"unrelated",7L,403L,null,null)));
                yield new SemanticClassTargets(classes,resolver).authorizeClassId(301,scope);
            }
            case "student" -> {
                when(students.findActiveAssistantIdentity(111L)).thenReturn(Optional.of(new StudentService.ActiveStudentIdentity(999L,1999L)));
                yield new SemanticStudentReader(students,mock(SemanticStudentIdentityLookup.class),classes,exams,resolver,50).authorizeReference(new SemanticQuery.FindStudent(null),new CanonicalReference(Kind.STUDENT,111),scope);
            }
            case "exam" -> {
                when(exams.getAssistantExam("matrix-a",501L,null)).thenReturn(Optional.of(new ExamService.AssistantExamDescriptor(999L,"unrelated",null,null)));
                yield new SemanticExamReader(exams,classes,new SemanticClassTargets(classes,resolver),resolver).authorizeReference(new SemanticQuery.FindExam(null),new CanonicalReference(Kind.EXAM,501),scope);
            }
            case "assignment" -> {
                when(assignments.getAssistantAssignment("matrix-a",601L,null,null)).thenReturn(Optional.of(new AssignmentService.AssistantAssignmentDescriptor(999L,"unrelated",List.of(),null,null)));
                yield new SemanticAssignmentReader(assignments,students,resolver).authorizeReference(new SemanticQuery.FindAssignment(null),new CanonicalReference(Kind.ASSIGNMENT,601),scope);
            }
            default -> throw new IllegalArgumentException("Unknown fixture");
        };
        assertThat(allowed).isFalse();
    }

    @org.junit.jupiter.api.Test void anotherStudentsClassMembershipCannotSatisfyTheRequestedStudentQualifier() {
        TenantContextHolder.setTenant("matrix-a");TenantContextHolder.setTenantId(7L);
        var students=mock(StudentService.class);var classes=mock(ClassService.class);
        when(students.findActiveAssistantIdentity(111L)).thenReturn(Optional.of(new StudentService.ActiveStudentIdentity(111L,1111L)));
        when(classes.getEnrolledClassesForStudents("matrix-a",List.of(111L))).thenReturn(List.of(new ClassService.EnrolledClassData(301L,"A반",999L)));
        var reader=new SemanticStudentReader(students,mock(SemanticStudentIdentityLookup.class),classes,mock(ExamService.class),new SemanticReferenceResolver(),50);
        var query=new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget(null,true,"A반"));
        assertThat(reader.authorizeReference(query,new CanonicalReference(Kind.STUDENT,111),new AccessScope(7,41,"OWNER",List.of(),List.of(),true))).isFalse();
    }

    private record StudentCase(boolean active,boolean exists,boolean permitted,String className,long classId,boolean allowed) {}
    static Stream<StudentCase> studentCases() {
        return Stream.of(new StudentCase(true,true,true,"A반",301,true),new StudentCase(true,true,true,"a반",301,true),
            new StudentCase(false,true,true,"A반",301,false),new StudentCase(true,false,true,"A반",301,false),
            new StudentCase(true,true,false,"A반",301,false),new StudentCase(true,true,true,"B반",301,false),
            new StudentCase(true,true,true,"A반",302,false));
    }
    @ParameterizedTest @MethodSource("studentCases")
    void classQualifiedStudentRequiresAnActiveCurrentStudentAndAnAssignedMatchingMembership(StudentCase example) {
        TenantContextHolder.setTenant("matrix-a");TenantContextHolder.setTenantId(7L);
        var students=mock(StudentService.class);var classes=mock(ClassService.class);
        when(students.findActiveAssistantIdentity(111L)).thenReturn(example.exists() && example.active()?Optional.of(new StudentService.ActiveStudentIdentity(111L,1111L)):Optional.empty());
        when(classes.getEnrolledClassesForStudents("matrix-a",List.of(111L))).thenReturn(List.of(new ClassService.EnrolledClassData(example.classId(),example.className(),111L)));
        var reader=new SemanticStudentReader(students,mock(SemanticStudentIdentityLookup.class),classes,mock(ExamService.class),new SemanticReferenceResolver(),50);
        var query=new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget(null,true,"A반"));
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),example.permitted()?List.of(111L):List.of(),true);
        assertThat(reader.authorizeReference(query,new CanonicalReference(Kind.STUDENT,111),scope)).isEqualTo(example.allowed());
        if (!example.permitted()) verifyNoInteractions(students,classes);
    }

    private record RefCase(String adapter,SemanticQuery query,Kind kind,long id,boolean found,boolean allowed) {}
    static Stream<RefCase> referenceCases() {
        var wrong=new SemanticQuery.ActiveCount(true);
        return Stream.of(new RefCase("student",wrong,Kind.STUDENT,111,true,false),new RefCase("class",wrong,Kind.CLASS,301,true,false),
            new RefCase("exam",wrong,Kind.EXAM,501,true,false),new RefCase("assignment",wrong,Kind.ASSIGNMENT,601,true,false),
            new RefCase("student",new SemanticQuery.FindStudent(null),Kind.EXAM,501,true,false),
            new RefCase("student",new SemanticQuery.FindStudent(null),Kind.CLASS,301,true,false),
            new RefCase("student",new SemanticQuery.StudentScores(null,null,0),Kind.EXAM,501,true,true),
            new RefCase("student",new SemanticQuery.StudentScores(null,null,0),Kind.EXAM,501,false,false),
            new RefCase("exam",new SemanticQuery.FindExam(null),Kind.CLASS,301,true,false),
            new RefCase("exam",new SemanticQuery.FindExam(null),Kind.STUDENT,111,true,false),
            new RefCase("exam",new SemanticQuery.ExamStatistics(null,List.of(),null),Kind.CLASS,301,true,true),
            new RefCase("exam",new SemanticQuery.ExamStatistics(null,List.of(),null),Kind.CLASS,301,false,false));
    }
    @ParameterizedTest @MethodSource("referenceCases")
    void optionalReferencesCannotCrossCapabilityOrResourceBoundaries(RefCase example) {
        TenantContextHolder.setTenant("matrix-a");TenantContextHolder.setTenantId(7L);
        var students=mock(StudentService.class);var classes=mock(ClassService.class);var exams=mock(ExamService.class);var assignments=mock(AssignmentService.class);
        var resolver=new SemanticReferenceResolver();var targets=new SemanticClassTargets(classes,resolver);
        when(classes.getAssistantClass("matrix-a",301L)).thenReturn(example.found()?Optional.of(new ClassService.ClassData(301L,"A반",7L,403L,null,null)):Optional.empty());
        when(exams.getAssistantExam("matrix-a",501L,null)).thenReturn(example.found()?Optional.of(new ExamService.AssistantExamDescriptor(501L,"exam",null,null)):Optional.empty());
        SemanticDomainReader reader=switch(example.adapter()) {
            case "student" -> new SemanticStudentReader(students,mock(SemanticStudentIdentityLookup.class),classes,exams,resolver,50);
            case "class" -> new SemanticClassReader(classes,students,mock(AuthService.class),targets,50);
            case "exam" -> new SemanticExamReader(exams,classes,targets,resolver);
            case "assignment" -> new SemanticAssignmentReader(assignments,students,resolver);
            default -> throw new IllegalArgumentException("Unknown adapter");
        };
        assertThat(reader.authorizeReference(example.query(),new CanonicalReference(example.kind(),example.id()),new AccessScope(7,41,"OWNER",List.of(),List.of(),true)))
            .isEqualTo(example.allowed());
        verify(exams,never()).summarizeAssistantExam(anyString(),anyLong(),any(),any());
        verify(assignments,never()).getAssistantSubmissionSummary(anyString(),anyLong(),any());
    }
    @org.junit.jupiter.api.Test void missingStudentCannotAuthorizeAPlanOrProduceAHint() {
        TenantContextHolder.setTenant("matrix-a");TenantContextHolder.setTenantId(7L);
        var reader=new SemanticStudentReader(mock(StudentService.class),mock(SemanticStudentIdentityLookup.class),mock(ClassService.class),mock(ExamService.class),new SemanticReferenceResolver(),50);
        var scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);var query=new SemanticQuery.FindStudent(null);
        var target=new com.lumie.ai.application.dto.response.SemanticConversationState.Binding(
            new com.lumie.ai.application.dto.response.SemanticConversationState.PendingSlot(0,com.lumie.ai.application.dto.response.SemanticConversationState.Slot.STUDENT,0),
            new com.lumie.ai.application.dto.response.SemanticConversationState.Resource(Kind.STUDENT,111,"missing",List.of()));
        var plan=new com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan(java.util.UUID.randomUUID(),0,query,List.of(target),"student_identity",scope.stamp());
        assertThat(reader.authorize(plan,scope)).isFalse();assertThat(reader.authorizeTarget(query,target,scope)).isFalse();
        assertThat(reader.projectModelTarget(query,target,scope)).isEmpty();
    }

}
