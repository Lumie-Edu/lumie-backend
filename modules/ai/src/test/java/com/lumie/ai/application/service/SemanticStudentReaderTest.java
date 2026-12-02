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
import java.time.Instant;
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
        when(students.findActiveChatbotIdentity(42L)).thenReturn(Optional.of(new StudentService.ActiveStudentIdentity(42L,1042L)));
        when(exams.getChatbotExam("synthetic-a",501L,null)).thenReturn(Optional.of(new ExamService.ChatbotExamDescriptor(501L,"E1","GRADED",null)));
        return new ResolvedPlan(UUID.randomUUID(),0,scoreQuery(),List.of(studentRef(),new Binding(new PendingSlot(0,Slot.EXAM,0),new Resource(Kind.EXAM,501,"E1",List.of()))),"student_exam_results",owner.stamp());
    }
    @Test void duplicateNamesWithoutClassAskForClassBeforeAnyClassOrExamLookup() {
        var query=scoreQuery();
        when(identities.findExact("김민준",null)).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(
                new StudentService.ChatbotStudentData(42L,"김민준",true),
                new StudentService.ChatbotStudentData(43L,"김민준",true)),true));
        var found=reader.prepare(query,0,owner,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query)));
        assertThat(found.resolution()).isEqualTo(Resolution.MISSING);
        assertThat(found.slot().slot()).isEqualTo(Slot.STUDENT);
        assertThat(found.choices()).isEmpty();
        verifyNoInteractions(classes,exams);
    }

    @Test void exactNameWithoutClassPreparesScoreHistoryWithoutClassLookup() {
        var query=new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("김민준",false,null),null,0);
        when(identities.findExact("김민준",null)).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(
                new StudentService.ChatbotStudentData(42L,"김민준",true)),true));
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
        when(students.findActiveChatbotIdentitiesByAccountIds(List.of(1043L),null,21)).thenReturn(List.of(student));
        when(students.findActiveChatbotIdentity(43L)).thenReturn(Optional.of(student));

        var material=reader.prepare(query,0,owner,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query)));
        assertThat(material.resolution()).isEqualTo(Resolution.READY);
        var plan=new ResolvedPlan(UUID.randomUUID(),0,query,material.resources(),material.population(),owner.stamp());
        var result=reader.read(plan,owner);
        assertThat(((Identified)result.values()).name()).isEqualTo("김민수");
        assertThat(((Identified)result.values()).details()).isEmpty();
        var lookupOrder=inOrder(auth,students);
        lookupOrder.verify(auth).findAccountsByDisplayName("김민수",1001);
        lookupOrder.verify(students).findActiveChatbotIdentitiesByAccountIds(List.of(1043L),null,21);
        lookupOrder.verify(students).findActiveChatbotIdentity(43L);
        verifyNoInteractions(classes,exams);
    }

    @Test void approximateNameIsNotUsedAsAnExactMatch() {
        var query=new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget("김민",false,null));
        when(identities.findExact("김민",null)).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(),true));
        assertThat(reader.prepare(query,0,owner,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query))).resolution()).isEqualTo(Resolution.NOT_FOUND);
    }
    @Test void canonicalStudentIdAndExamIdStaySeparateAndStoredGradeIsPreserved() {
        var plan=scorePlan();
        when(exams.getChatbotStudentHistory("synthetic-a",42L,501L,0,50)).thenReturn(new ExamService.ChatbotScoreHistory(List.of(
                new ExamService.ChatbotHistoryScore(42L,501L,"E1",80,4,null,"GRADED",null)),1,0,50,false));
        var result=reader.read(plan,owner);
        assertThat(((StudentScores)result.values()).studentId()).isEqualTo(42L);
        assertThat(((StudentScores)result.values()).scores().getFirst().grade()).isEqualTo(4);
        assertThat(reader.render(result)).contains("김민준","E1","80점","4등급");
        verify(exams,never()).getChatbotStudentHistory("synthetic-a",1042L,501L,0,50);
    }
    @Test void wrongStudentFromTheOfficialAdapterCannotBecomeAnAnswer() {
        var plan=scorePlan();
        when(exams.getChatbotStudentHistory("synthetic-a",42L,501L,0,50)).thenReturn(new ExamService.ChatbotScoreHistory(List.of(
                new ExamService.ChatbotHistoryScore(43L,501L,"E1",80,4,null,"GRADED",null)),1,0,50,false));
        assertThatThrownBy(() -> reader.read(plan,owner)).isInstanceOf(BusinessException.class);
    }
    @Test void absentStudentScoresAreNotRenderedAsZeroPoints() {
        var plan=scorePlan();
        when(exams.getChatbotStudentHistory("synthetic-a",42L,501L,0,50)).thenReturn(new ExamService.ChatbotScoreHistory(List.of(),0,0,50,false));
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
        var matched=outcome.equals("no_class")?List.<ClassService.ChatbotClassMatch>of():List.of(new ClassService.ChatbotClassMatch(301L,"A반",null,null));
        when(classes.findExactChatbotClasses("synthetic-a","A반",permittedClasses)).thenReturn(new ClassService.ChatbotClassMatches(matched,outcome.equals("over_limit")?21:outcome.equals("incomplete_classes")?2:matched.size()));
        if (outcome.equals("matched") || outcome.equals("incomplete_classes")) {
            when(classes.getChatbotCurrentCohort("synthetic-a",List.of(301L),permittedStudents)).thenReturn(new ClassService.CurrentStudentCohort(List.of(42L),1));
            when(identities.findExact("김민준",List.of(42L))).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(new StudentService.ChatbotStudentData(42L,"김민준",true)),true));
            when(classes.getEnrolledClassesForStudents("synthetic-a",List.of(42L))).thenReturn(List.of(new ClassService.EnrolledClassData(301L,"A반",42L),
                    new ClassService.EnrolledClassData(302L,"B반",42L),new ClassService.EnrolledClassData(999L,"other-student-only",43L)));
        } else if (outcome.equals("no_class")) {
            when(identities.findExact("김민준",List.of())).thenReturn(new SemanticStudentIdentityLookup.Matches(List.of(),true));
        }
        var result=reader.prepare(query,0,scope,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query)));
        verify(classes).findExactChatbotClasses("synthetic-a","A반",permittedClasses);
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
            verify(classes).getChatbotCurrentCohort("synthetic-a",List.of(301L),permittedStudents);
            verify(classes).getEnrolledClassesForStudents("synthetic-a",List.of(42L));verify(identities).findExact("김민준",List.of(42L));
            verifyNoInteractions(students);verifyNoMoreInteractions(classes,identities);
        }
        verifyNoInteractions(exams);
    }

    @Test
    void boundedHistoryKeepsPassFailAndDisclosesThePaginationCap() {
        var paged = new SemanticStudentReader(students, identities, classes, exams, new SemanticReferenceResolver(), 2);
        var plan = historyPlan(2);
        var passing = new ExamService.ChatbotHistoryScore(42L, 501L, "기말", 90, null, true, "PASS_FAIL", null);
        var failing = new ExamService.ChatbotHistoryScore(42L, 502L, "중간", 70, null, false, "PASS_FAIL", null);
        var graded = new ExamService.ChatbotHistoryScore(42L, 503L, "정기", 80, 2, null, "GRADED", null);
        var stored = new ExamService.ChatbotHistoryScore(42L, 504L, "보충", 75, 3, null, "GRADED", null);
        when(exams.getChatbotStudentHistory("synthetic-a", 42L, null, 2, 2))
                .thenReturn(new ExamService.ChatbotScoreHistory(List.of(passing, failing), 9, 2, 2, true));
        when(exams.getChatbotStudentHistory("synthetic-a", 42L, null, 3, 2))
                .thenReturn(new ExamService.ChatbotScoreHistory(List.of(graded, stored), 9, 3, 2, true));
        var result = paged.read(plan, owner);
        var evidence = (StudentScores) result.values();
        assertThat(result.complete()).isFalse();
        assertThat(evidence.truncated()).isTrue();
        assertThat(evidence.scores()).extracting(ScoreRow::examId).containsExactly(501L, 502L, 503L, 504L);
        assertThat(paged.render(result)).contains("학업 등급 산출 불가 · P", "학업 등급 산출 불가 · NP", "일부이며 안전 조회 한도");
        verify(exams, never()).getChatbotStudentHistory("synthetic-a", 42L, null, 4, 2);
    }

    @Test
    void exactFinalPageCanBeCompleteWithoutReturningAnEarlierPage() {
        var paged = new SemanticStudentReader(students, identities, classes, exams, new SemanticReferenceResolver(), 2);
        var plan = historyPlan(3);
        when(exams.getChatbotStudentHistory("synthetic-a", 42L, null, 3, 2))
                .thenReturn(new ExamService.ChatbotScoreHistory(List.of(scoreRow(501L, 80)), 7, 3, 2, false));
        var result = paged.read(plan, owner);
        var evidence = (StudentScores) result.values();
        assertThat(result.complete()).isTrue();
        assertThat(evidence.truncated()).isFalse();
        assertThat(evidence.scores()).hasSize(1);
        verify(exams, never()).getChatbotStudentHistory("synthetic-a", 42L, null, 2, 2);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"wrong_page", "wrong_size", "changed_total", "conflicting_score", "missing_row"})
    void conflictingPageEvidenceCannotBeRenderedAsAnOfficialScoreHistory(String fault) {
        var paged = new SemanticStudentReader(students, identities, classes, exams, new SemanticReferenceResolver(), 2);
        var plan = historyPlan(0);
        when(exams.getChatbotStudentHistory("synthetic-a", 42L, null, 0, 2))
                .thenReturn(new ExamService.ChatbotScoreHistory(List.of(scoreRow(501L, 80), scoreRow(502L, 90)), 3, 0, 2, true));
        var nextRows = switch (fault) {
            case "conflicting_score" -> List.of(scoreRow(501L, 82));
            case "missing_row" -> List.<ExamService.ChatbotHistoryScore>of();
            default -> List.of(scoreRow(503L, 70));
        };
        when(exams.getChatbotStudentHistory("synthetic-a", 42L, null, 1, 2))
                .thenReturn(new ExamService.ChatbotScoreHistory(nextRows, fault.equals("changed_total") ? 4 : 3,
                        fault.equals("wrong_page") ? 0 : 1, fault.equals("wrong_size") ? 50 : 2, false));
        assertThatThrownBy(() -> paged.read(plan, owner)).isInstanceOf(BusinessException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"unique", "missing", "ambiguous", "over_limit", "partial"})
    void studentScorePreparationUsesTheOfficialExamWithinTheSameInstructorScope(String examMatch) {
        var teacher = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(301L), List.of(42L), true);
        var query = scoreQuery();
        var state = SemanticContextTransitions.begin(SemanticConversationState.empty(0), List.of(query));
        when(identities.findExact("김민준", List.of(42L))).thenReturn(
                new SemanticStudentIdentityLookup.Matches(List.of(new StudentService.ChatbotStudentData(42L, "김민준", true)), true));
        var firstExam = new ExamService.ChatbotExamDescriptor(501L, "E1", "GRADED", "2026-12-01");
        var secondExam = new ExamService.ChatbotExamDescriptor(502L, "E1", "GRADED", null);
        var matches = switch (examMatch) {
            case "missing" -> new ExamService.ChatbotExamMatches(List.of(), 0);
            case "ambiguous" -> new ExamService.ChatbotExamMatches(List.of(firstExam, secondExam), 2);
            case "over_limit" -> new ExamService.ChatbotExamMatches(List.of(firstExam), 21);
            case "partial" -> new ExamService.ChatbotExamMatches(List.of(firstExam), 2);
            default -> new ExamService.ChatbotExamMatches(List.of(firstExam), 1);
        };
        when(exams.findExactChatbotExams("synthetic-a", "E1", List.of(42L))).thenReturn(matches);
        var prepared = reader.prepare(query, 0, teacher, state);
        var resolution = switch (examMatch) {
            case "unique" -> Resolution.READY;
            case "missing" -> Resolution.NOT_FOUND;
            case "ambiguous" -> Resolution.SELECTION;
            default -> Resolution.LIMITED;
        };
        assertThat(prepared.resolution()).isEqualTo(resolution);
        if (resolution == Resolution.READY) {
            assertThat(prepared.resources()).extracting(binding -> binding.resource().id()).containsExactly(42L, 501L);
        } else {
            assertThat(prepared.slot().slot()).isEqualTo(Slot.EXAM);
            assertThat(prepared.resources()).isEmpty();
        }
        if (resolution == Resolution.SELECTION) {
            assertThat(prepared.choices()).extracting(choice -> choice.resource().disambiguators())
                    .containsExactly(List.of("등록: 2026-12-01"), List.of());
        }
        verify(exams, never()).getChatbotStudentHistory(anyString(), anyLong(), any(), anyInt(), anyInt());
        verifyNoInteractions(classes);
    }

    @Test
    void incompleteStudentSearchDoesNotProceedToTheExamOrPublishCandidates() {
        var query = scoreQuery();
        when(identities.findExact("김민준", null)).thenReturn(new SemanticStudentIdentityLookup.Matches(
                List.of(new StudentService.ChatbotStudentData(42L, "김민준", true)), false));
        var prepared = reader.prepare(query, 0, owner,
                SemanticContextTransitions.begin(SemanticConversationState.empty(0), List.of(query)));
        assertThat(prepared.resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(prepared.slot().slot()).isEqualTo(Slot.STUDENT);
        assertThat(prepared.choices()).isEmpty();
        verifyNoInteractions(exams, classes);
    }

    @Test
    void refreshedStudentBindingDoesNotReuseAnOldNameOrDiscloseClassDetails() {
        var query = new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget(null, true, null));
        var slot = new PendingSlot(0, Slot.STUDENT, 0);
        var waiting = SemanticContextTransitions.waitForSelection(
                SemanticContextTransitions.begin(SemanticConversationState.empty(0), List.of(query)), 3L, slot,
                List.of(new Choice("student", new Resource(Kind.STUDENT, 42L, "이전 이름", List.of("이전 반")))),
                Instant.now().plusSeconds(120));
        var selected = SemanticContextTransitions.choose(waiting, 3L, waiting.contextVersion(), "student", Instant.now()).orElseThrow();
        when(students.findActiveChatbotIdentity(42L)).thenReturn(Optional.of(new StudentService.ActiveStudentIdentity(42L, 1042L)));
        when(identities.current(42L)).thenReturn(Optional.of(new StudentService.ChatbotStudentData(42L, "현재 이름", true)));
        var prepared = reader.prepare(query, 0, owner, selected);
        assertThat(prepared.resources()).containsExactly(
                new Binding(slot, new Resource(Kind.STUDENT, 42L, "현재 이름", List.of())));

        when(students.findActiveChatbotIdentity(42L)).thenReturn(Optional.empty());
        assertThat(reader.prepare(query, 0, owner, selected).resolution()).isEqualTo(Resolution.LIMITED);
        verify(identities).current(42L);
        verifyNoInteractions(classes, exams);
    }

    private ResolvedPlan historyPlan(int page) {
        when(students.findActiveChatbotIdentity(42L)).thenReturn(Optional.of(new StudentService.ActiveStudentIdentity(42L, 1042L)));
        var query = new SemanticQuery.StudentScores(new SemanticQuery.StudentTarget("김민준", false, null), null, page);
        return new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(studentRef()), "student_exam_results", owner.stamp());
    }

    private static ExamService.ChatbotHistoryScore scoreRow(long examId, int score) {
        return new ExamService.ChatbotHistoryScore(42L, examId, "공식 시험", score, 2, null, "GRADED", null);
    }
}
