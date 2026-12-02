package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.student.api.StudentService;
import com.lumie.ai.adapter.out.academy.SemanticStudentIdentityLookup;
import com.lumie.classroom.api.ClassService;
import com.lumie.exam.api.ExamService;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.common.tenant.TenantContextHolder;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SemanticIdentityNameLookupTest {
    private final SemanticStudentIdentityLookup students=mock(SemanticStudentIdentityLookup.class);
    private final ClassService classes=mock(ClassService.class);
    private final ExamService exams=mock(ExamService.class);
    private final AssignmentService assignments=mock(AssignmentService.class);
    private final AccessScope instructor=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(111L),true);
    @BeforeEach void setup() { TenantContextHolder.setTenant("tenant-a");TenantContextHolder.setTenantId(7L); }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    private JsonNode lookup(String kind,String text,AccessScope scope) {
        var adapter=new com.lumie.ai.adapter.out.academy.SemanticIdentityNameLookupAdapter(students,classes,exams,assignments);
        var identityKind=com.lumie.ai.application.dto.request.SemanticTurnRequests.IdentityKind.valueOf(kind.toUpperCase(java.util.Locale.ROOT));
        return new ObjectMapper().valueToTree(adapter.lookup(identityKind,text,scope));
    }
    @ParameterizedTest @ValueSource(strings={"OWNER","MANAGER","INSTRUCTOR"})
    void allKindsUseExistingExactLookupAndCurrentRoleArguments(String role) throws Exception {
        var scope=new AccessScope(7,41,role,List.of(301L),List.of(111L),true);
        var studentIds=role.equals("INSTRUCTOR")?scope.studentIds():null;
        var classIds=role.equals("INSTRUCTOR")?scope.classIds():null;
        when(students.findExact("이름",studentIds)).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(new StudentService.ChatbotStudentData(111L,"이름",true)),true));
        when(classes.findExactChatbotClasses("tenant-a","이름",classIds)).thenReturn(new ClassService.ChatbotClassMatches(List.of(new ClassService.ChatbotClassMatch(301L,"이름","private teacher","private date")),1));
        when(exams.findExactChatbotExams("tenant-a","이름",studentIds)).thenReturn(new ExamService.ChatbotExamMatches(List.of(exam(21,"이름")),1));
        when(assignments.findExactChatbotAssignments("tenant-a","이름",classIds,studentIds)).thenReturn(new AssignmentService.ChatbotAssignmentMatches(List.of(new AssignmentService.ChatbotAssignmentDescriptor(31L,"이름",List.of(301L),"private due","private date")),1,true));
        for (String kind:List.of("student","class","exam","assignment")) {
            var result=lookup(kind,"이름",scope);
            assertThat(result.path("complete").asBoolean()).isTrue();assertThat(result.path("names").get(0).asText()).isEqualTo("이름");
            assertThat(result.toString()).doesNotContain("111","301","21","31","private","phone","category","id","contacts");
        }
        verify(students).findExact("이름",studentIds);verify(classes).findExactChatbotClasses("tenant-a","이름",classIds);
        verify(exams).findExactChatbotExams("tenant-a","이름",studentIds);verify(assignments).findExactChatbotAssignments("tenant-a","이름",classIds,studentIds);
        verifyNoMoreInteractions(students,classes,exams,assignments);
    }
    private ExamService.ChatbotExamDescriptor exam(long id,String name) { return new ExamService.ChatbotExamDescriptor(id,name,"private category","private date"); }
    @Test void duplicateDisplayNamesDoNotAssertUniqueCanonicalIdentity() throws Exception {
        when(exams.findExactChatbotExams("tenant-a","Title",instructor.studentIds())).thenReturn(new ExamService.ChatbotExamMatches(List.of(exam(21,"Title"),exam(22,"Title")),2));
        var result=lookup("exam","Title",instructor);
        assertThat(result.path("complete").asBoolean()).isTrue();assertThat(result.path("names")).hasSize(1);
    }
    @ParameterizedTest @ValueSource(strings={"negative","truncated","oversize","wrong_name","duplicate_id","blank","too_long","null_result"})
    void inconsistentOrTruncatedResultsNeverReturnPartialNames(String problem) throws Exception {
        List<ExamService.ChatbotExamDescriptor> rows=List.of(exam(21,"Title"));long total=1;
        switch(problem) {
            case "negative" -> total=-1;
            case "truncated" -> total=2;
            case "oversize" -> total=21;
            case "wrong_name" -> rows=List.of(exam(21,"Other"));
            case "duplicate_id" -> { rows=List.of(exam(21,"Title"),exam(21,"Title"));total=2; }
            case "blank" -> rows=List.of(exam(21," "));
            case "too_long" -> rows=List.of(exam(21,"x".repeat(201)));
            case "null_result" -> { }
            default -> throw new IllegalArgumentException(problem);
        }
        when(exams.findExactChatbotExams("tenant-a","Title",instructor.studentIds())).thenReturn(problem.equals("null_result")?null:new ExamService.ChatbotExamMatches(rows,total));
        var result=lookup("exam","Title",instructor);
        assertThat(result.path("complete").asBoolean()).isFalse();assertThat(result.path("names")).isEmpty();
    }
    @Test void incompleteScopeDoesNotQueryAnyDomain() throws Exception {
        var result=lookup("exam","Title",new AccessScope(7,41,"INSTRUCTOR",List.of(),List.of(),false));
        assertThat(result.path("complete").asBoolean()).isFalse();verifyNoInteractions(students,classes,exams,assignments);
    }
    @Test void invisibleAndUnmatchedResultsShareAnEmptyCompleteResponse() throws Exception {
        when(exams.findExactChatbotExams("tenant-a","Title",instructor.studentIds())).thenReturn(new ExamService.ChatbotExamMatches(List.of(),0));
        var result=lookup("exam","Title",instructor);
        assertThat(result.path("complete").asBoolean()).isTrue();assertThat(result.path("names")).isEmpty();
    }
    @Test void incompleteAssignmentMatchesAreNotBlessedAsComplete() throws Exception {
        when(assignments.findExactChatbotAssignments("tenant-a","Title",instructor.classIds(),instructor.studentIds())).thenReturn(new AssignmentService.ChatbotAssignmentMatches(List.of(),0,false));
        assertThat(lookup("assignment","Title",instructor).path("complete").asBoolean()).isFalse();
    }
    @Test void instructorWithEmptyScopeNeverFallsBackToAcademyWideLookup() {
        var empty=new AccessScope(7,41,"INSTRUCTOR",List.of(),List.of(),true);
        when(exams.findExactChatbotExams("tenant-a","Title",List.of())).thenReturn(new ExamService.ChatbotExamMatches(List.of(),0));
        assertThat(lookup("exam","Title",empty).path("names")).isEmpty();
        verify(exams).findExactChatbotExams("tenant-a","Title",List.of());
    }
    @Test void currentExactCaseAndWhitespaceEquivalenceIsPreservedWithoutFuzzySearch() {
        when(exams.findExactChatbotExams("tenant-a"," TITLE ",instructor.studentIds())).thenReturn(new ExamService.ChatbotExamMatches(List.of(exam(21,"Title")),1));
        var result=lookup("exam"," TITLE ",instructor);
        assertThat(result.path("complete").asBoolean()).isTrue();assertThat(result.path("names").get(0).asText()).isEqualTo("Title");
        verify(exams).findExactChatbotExams("tenant-a"," TITLE ",instructor.studentIds());
    }

}
