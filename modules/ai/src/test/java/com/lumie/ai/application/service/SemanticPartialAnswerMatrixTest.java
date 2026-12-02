package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.*;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;

class SemanticPartialAnswerMatrixTest {
    private record Case(SemanticQuery query,List<Binding> bindings,String population,String expectedLabel) {}
    private static final SemanticQuery.Target T=new SemanticQuery.Target("failed-target",false);
    private static final SemanticQuery.StudentTarget S=new SemanticQuery.StudentTarget("failed-student",false,null);
    private static Binding ref(Slot slot,int ordinal,Kind kind,long id) {return new Binding(new PendingSlot(1,slot,ordinal),new Resource(kind,id,"failed-target",List.of()));}
    static Stream<Case> cases() {
        return Stream.of(
            new Case(new SemanticQuery.ActiveCount(true),List.of(),"active_students","활성 학생 수"),
            new Case(new SemanticQuery.ActiveList(true,0),List.of(),"active_students","활성 학생 명단"),
            new Case(new SemanticQuery.ClassMembers(T,0),List.of(ref(Slot.CLASS,0,Kind.CLASS,301)),"current_class_members","반 수강 명단"),
            new Case(new SemanticQuery.DistinctStudents(List.of(T)),List.of(ref(Slot.CLASSES,0,Kind.CLASS,301)),"class_union","반 고유 학생 수"),
            new Case(new SemanticQuery.FindStudent(S),List.of(ref(Slot.STUDENT,0,Kind.STUDENT,42)),"student_identity","학생 조회"),
            new Case(new SemanticQuery.StudentScores(S,null,0),List.of(ref(Slot.STUDENT,0,Kind.STUDENT,42)),"student_exam_results","학생 성적"),
            new Case(new SemanticQuery.FindExam(T),List.of(ref(Slot.EXAM,0,Kind.EXAM,502)),"exam_identity","시험 조회"),
            new Case(new SemanticQuery.ExamStatistics(T,List.of(),null),List.of(ref(Slot.EXAM,0,Kind.EXAM,502)),"official_exam_results","시험 통계"),
            new Case(new SemanticQuery.FindAssignment(T),List.of(ref(Slot.ASSIGNMENT,0,Kind.ASSIGNMENT,601)),"assignment_identity","과제 조회"),
            new Case(new SemanticQuery.SubmissionStatistics(T,true),List.of(ref(Slot.ASSIGNMENT,0,Kind.ASSIGNMENT,601)),"assignment_recipients","미제출자"),
            new Case(new SemanticQuery.SubmissionStatistics(T,false),List.of(ref(Slot.ASSIGNMENT,0,Kind.ASSIGNMENT,601)),"assignment_recipients","제출률"),
            new Case(new SemanticQuery.AnnouncementAudience(T), List.of(ref(Slot.ANNOUNCEMENT, 0, Kind.ANNOUNCEMENT, 710)),
                    "announcement_audience", "공지 공개 범위"),
            new Case(new SemanticQuery.QnaAnswerStatus(T), List.of(ref(Slot.QNA, 0, Kind.QNA, 720)),
                    "qna_answer_status", "질문 답변 상태"),
            new Case(new SemanticQuery.ExamGradeProjection(T, SemanticQuery.GradingType.RELATIVE, 5, 80, null),
                    List.of(ref(Slot.EXAM, 0, Kind.EXAM, 502)), "exam_grade_projection", "시험 등급"),
            new Case(new SemanticQuery.ExamAndQnaOverview(T.name()), List.of(), "exam_qna_overview", "시험 평균과 미답변 질문 수"),
            new Case(new SemanticQuery.AssignmentScoreComparison(T.name(), S.name()), List.of(),
                    "assignment_score_comparison", "과제와 연결 시험의 공식 점수"),
            new Case(new SemanticQuery.AssignmentUnsubmittedHistory(T.name(), Instant.EPOCH), List.of(),
                    "assignment_unsubmitted_history", "과거 과제 미제출 명단"),
            new Case(new SemanticQuery.ClassCancellationNoticePreview(T.name()), List.of(),
                    "class_cancellation_notice_preview", "반 휴강 공지 미리보기"),
            new Case(new SemanticQuery.SchedulePreview(1, 9, 30, "failed-target"), List.of(),
                    "assistant_weekly_reminders", "예약 미리보기"),
            new Case(new SemanticQuery.CurrentTenantBranding(SemanticQuery.BrandingProjection.LOGO), List.of(),
                    "tenant_branding", "학원 표시 이름과 로고"),
            new Case(new SemanticQuery.ClassInstructor(T.name()), List.of(), "current_class_instructor", "현재 담당 강사"),
            new Case(new SemanticQuery.OmrJobStatus(new SemanticQuery.Target("J51", false)),
                    List.of(ref(Slot.GRADING_JOB, 0, Kind.GRADING_JOB, 51)), "omr_job_status", "OMR 채점 상태")
        );
    }
    @ParameterizedTest @MethodSource("cases")
    void partialCompletionNamesOnlyTheMissingApprovedMetricAndRetainsSuccessfulFacts(Case example) {
        var mapper=new ObjectMapper().findAndRegisterModules();var persistence=mock(SemanticTurnPersistencePort.class);
        var reader=mock(SemanticDomainReader.class);var policy=mock(SemanticAuthorizationService.class);
        var states = new SemanticStateStore();
        var evidenceStore = new SemanticEvidenceStore();
        var service=new SemanticExecutionService(persistence,states,evidenceStore,policy,SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());
        var conversation=new ChatbotConversation(41L,"partial-matrix",Instant.now().plusSeconds(3600));ReflectionTestUtils.setField(conversation,"id",3L);
        var turn=new ChatbotTurn(conversation,41L,"partial-matrix","hash","question",null,Instant.now().plusSeconds(45));ReflectionTestUtils.setField(turn,"id",12L);
        var token=turn.claim(Instant.now(),Instant.now().plusSeconds(15));var scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
        when(persistence.findIdentity(12L)).thenReturn(Optional.of(new SemanticTurnPersistencePort.TurnIdentity(3L,41L)));
        when(persistence.lockConversation(3L,41L)).thenReturn(Optional.of(conversation));when(persistence.lockTurn(12L)).thenReturn(Optional.of(turn));
        when(policy.current(41L)).thenReturn(scope);when(reader.supports(any())).thenReturn(true);when(reader.authorize(any(),eq(scope))).thenReturn(true);
        var success=new SemanticQuery.ExamStatistics(new SemanticQuery.Target("successful-exam",false),List.of(),null);
        var refs=List.of(new Binding(new PendingSlot(0,Slot.EXAM,0),new Resource(Kind.EXAM,501,"successful-exam",List.of())));
        when(reader.prepare(eq(success),eq(0),eq(scope),any())).thenReturn(Material.ready("official_exam_results",refs));
        when(reader.prepare(eq(example.query()),eq(1),eq(scope),any())).thenReturn(Material.ready(example.population(),example.bindings()));
        when(reader.valueType(success)).thenAnswer(call->ExamStats.class);
        var prepared=service.prepare(12L,new Prepare(1,token,0L,Mode.NEW,Scope.CURRENT,List.of(success,example.query())));
        var value=new ExamStats(3,80.0,List.of(new ScoreBand("official",3,100)));
        var result=new Result(success.metric(),success,"official_exam_results",refs,value,new AccessScope(7,41,"OWNER",List.of(),List.of(1L,2L,3L),true),Instant.now(),true);
        when(reader.read(any(),eq(scope))).thenReturn(result);when(reader.render(result)).thenReturn("successful-exam 평균 80.00점");
        var first=service.read(12L,new Read(1,token,prepared.contextVersion(),prepared.plans().getFirst().id(),success,"successful-read"));
        service.complete(new Complete(12L,1,token,"partial","completed",List.of(first.evidenceId()),Template.UNAVAILABLE,"untrusted worker text"));
        assertThat(turn.getResponseJson().path("text").asText()).contains("80.00점","조회하지 못한 항목: "+example.expectedLabel()).doesNotContain("failed-target","failed-student","untrusted worker text");
        var output = evidenceStore.loadOutput(turn).orElseThrow();
        assertThat(output.scopes()).singleElement().satisfies(item -> {
            assertThat(item.population()).isEqualTo("official_exam_results");
            assertThat(item.references()).containsExactly(new CanonicalReference(Kind.EXAM, 501));
        });
        assertThat(states.load(conversation).state().lastSuccessfulPlan())
                .extracting(ResolvedPlan::id).containsExactly(prepared.plans().getFirst().id());
        assertThat(turn.getStatus()).isEqualTo("COMPLETED");
        verify(reader, times(1)).read(any(), eq(scope));
    }
}
