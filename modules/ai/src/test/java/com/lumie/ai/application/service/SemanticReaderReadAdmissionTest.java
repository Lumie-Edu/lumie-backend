package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.lumie.ai.adapter.out.academy.*;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamService;
import com.lumie.student.api.StudentService;
import com.lumie.auth.api.AuthService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SemanticReaderReadAdmissionTest {
    private final StudentService students=mock(StudentService.class);
    private final ClassService classes=mock(ClassService.class);
    private final ExamService exams=mock(ExamService.class);
    private final AssignmentService assignments=mock(AssignmentService.class);
    private final SemanticReferenceResolver resolver=new SemanticReferenceResolver();
    private final SemanticClassTargets targets=new SemanticClassTargets(classes,resolver);
    private record Case(SemanticDomainReader reader,SemanticQuery query,List<Binding> refs) {}
    private Binding ref(Slot slot,Kind kind,long id) { return new Binding(new PendingSlot(0,slot,0),new Resource(kind,id,"fixture",List.of())); }
    private Case capability(String kind) {
        var named=new SemanticQuery.Target("fixture",false);
        return switch(kind) {
            case "count" -> new Case(new SemanticActiveStudentsReader(students),new SemanticQuery.ActiveCount(true),List.of());
            case "list" -> new Case(new SemanticStudentListReader(students,mock(AuthService.class),2),new SemanticQuery.ActiveList(true,0),List.of());
            case "class" -> new Case(new SemanticClassReader(classes,students,mock(AuthService.class),targets,2),new SemanticQuery.ClassMembers(named,0),List.of(ref(Slot.CLASS,Kind.CLASS,301)));
            case "student" -> new Case(new SemanticStudentReader(students,mock(SemanticStudentIdentityLookup.class),classes,exams,resolver,2),new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("fixture",false,null),null,0),List.of(ref(Slot.STUDENT,Kind.STUDENT,42)));
            case "exam" -> new Case(new SemanticExamReader(exams,classes,targets,resolver),new SemanticQuery.ExamStatistics(named,List.of(),null),List.of(ref(Slot.EXAM,Kind.EXAM,501)));
            case "assignment" -> new Case(new SemanticAssignmentReader(assignments,students,resolver),new SemanticQuery.SubmissionStatistics(named,true),List.of(ref(Slot.ASSIGNMENT,Kind.ASSIGNMENT,601)));
            default -> throw new IllegalArgumentException("Unknown fixture");
        };
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    @ParameterizedTest @ValueSource(strings={"count","list","class","student","exam","assignment"})
    void aReaderCannotExecuteFactsForAnotherPopulation(String kind) {
        TenantContextHolder.setTenant("admission-a");TenantContextHolder.setTenantId(7L);
        var example=capability(kind);var scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
        var plan=new ResolvedPlan(UUID.randomUUID(),0,example.query(),example.refs(),"foreign_population",scope.stamp());
        assertThatThrownBy(() -> example.reader().read(plan,scope)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(students,classes,exams,assignments);
    }
}
