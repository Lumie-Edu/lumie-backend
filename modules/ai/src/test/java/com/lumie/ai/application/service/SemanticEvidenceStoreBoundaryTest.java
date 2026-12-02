package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.exam.api.ExamChatbotService.GradeMode;
import com.lumie.exam.api.ExamChatbotService.GradeOutcome;
import com.lumie.exam.api.ExamChatbotService.GradeRow;
import com.lumie.exam.api.ExamChatbotService.JobState;
import com.lumie.exam.api.ExamChatbotService.PassOutcome;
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
                    new ContentAudience("TARGETED",0),com.lumie.ai.application.dto.response.SemanticConversationState.Kind.ANNOUNCEMENT),
            new Projection(new SemanticQuery.QnaAnswerStatus(target), new SemanticQuery.QnaAnswerStatus(null),
                    new ContentQnaStatus(true, 1, 1), com.lumie.ai.application.dto.response.SemanticConversationState.Kind.QNA),
            new Projection(new SemanticQuery.QnaSummary(target), new SemanticQuery.QnaSummary(null),
                    new ContentText("sensitive-name", List.of("sensitive-detail"), false),
                    com.lumie.ai.application.dto.response.SemanticConversationState.Kind.QNA),
            new Projection(new SemanticQuery.QnaUnanswered(6, false), new SemanticQuery.QnaUnanswered(null, false),
                    new ContentQnaList(List.of("sensitive-name"), 1), null),
            new Projection(new SemanticQuery.AnnouncementTargetNames("sensitive-lookup"), new SemanticQuery.AnnouncementTargetNames(null),
                    new AnnouncementTargetNamesEvidence(AnnouncementTargetsOutcome.TARGETED,
                            "sensitive-lookup", 1, List.of("sensitive-name"), 0), null),
            new Projection(new SemanticQuery.AnnouncementGroups("sensitive-lookup"), new SemanticQuery.AnnouncementGroups(null),
                    new AnnouncementGroupsEvidence(AnnouncementGroupsOutcome.FOUND, "sensitive-lookup",
                            List.of("sensitive-name"), List.of("sensitive-detail"), false, false), null),
            new Projection(new SemanticQuery.ClassRemovalAnnouncementImpact("sensitive-lookup"),
                    new SemanticQuery.ClassRemovalAnnouncementImpact(null),
                    new ClassRemovalAnnouncementEvidence(ClassRemovalOutcome.FOUND, "sensitive-lookup", 1, 2), null),
            new Projection(new SemanticQuery.QuestionAuthorCheck("sensitive-lookup"), new SemanticQuery.QuestionAuthorCheck(null),
                    new QuestionAuthorEvidence(QuestionAuthorOutcome.FOUND, "sensitive-lookup", "sensitive-name"), null),
            new Projection(new SemanticQuery.AssignmentScoreComparison("sensitive-lookup", "sensitive-name"),
                    new SemanticQuery.AssignmentScoreComparison(null, null),
                    new AssignmentScoreComparisonEvidence(AssignmentScoreComparisonOutcome.VERIFIED,
                            "sensitive-lookup", "sensitive-name", 78, 84), null),
            new Projection(new SemanticQuery.AssignmentUnsubmittedHistory("sensitive-lookup", Instant.EPOCH),
                    new SemanticQuery.AssignmentUnsubmittedHistory(null, null),
                    new AssignmentUnsubmittedHistoryEvidence(AssignmentUnsubmittedHistoryOutcome.FOUND, "sensitive-lookup",
                            Instant.EPOCH, List.of("sensitive-name"), 0, false), null),
            new Projection(new SemanticQuery.AssignmentRecipientEligibility("sensitive-lookup", "sensitive-name", "sensitive-detail"),
                    new SemanticQuery.AssignmentRecipientEligibility(null, null, null),
                    new AssignmentRecipientEligibilityEvidence(AssignmentEligibilityOutcome.FOUND, "sensitive-lookup",
                            "sensitive-name", "sensitive-detail", true, false), null),
            new Projection(new SemanticQuery.ExamPassRateCoverage("sensitive-lookup"), new SemanticQuery.ExamPassRateCoverage(null),
                    new ExamPassRateCoverageEvidence(ExamPassRateCoverageOutcome.AVAILABLE, "sensitive-lookup", 2, 1), null),
            new Projection(new SemanticQuery.ExamAndQnaOverview("sensitive-lookup"), new SemanticQuery.ExamAndQnaOverview(null),
                    new ExamQnaOverviewEvidence(ExamOverviewOutcome.AVAILABLE, "sensitive-lookup", 2,
                            java.math.BigDecimal.valueOf(80), 1), null),
            new Projection(new SemanticQuery.ExamRegistrationCheck("sensitive-lookup"), new SemanticQuery.ExamRegistrationCheck(null),
                    new ExamRegistrationEvidence(ExamRegistrationOutcome.FOUND, "sensitive-lookup", 2, 1, 0, false), null),
            new Projection(new SemanticQuery.RelativeClassGradeProjection("sensitive-lookup", "sensitive-name", 5),
                    new SemanticQuery.RelativeClassGradeProjection(null, null, 5),
                    new ClassGradeEvidence(ClassGradeOutcome.AVAILABLE, "sensitive-lookup", "sensitive-name",
                            5, true, false, List.of()), null),
            new Projection(new SemanticQuery.StaffActivation("sensitive-lookup"), new SemanticQuery.StaffActivation(null),
                    new StaffActivationEvidence(StaffActivationOutcome.ACTIVE), null),
            new Projection(new SemanticQuery.ClassInstructor("sensitive-lookup"), new SemanticQuery.ClassInstructor(null),
                    new ClassInstructorEvidence(ClassInstructorOutcome.FOUND, "sensitive-name"), null),
            new Projection(new SemanticQuery.AnnouncementReaderCount(target), new SemanticQuery.AnnouncementReaderCount(null),
                    new Count(2), Kind.ANNOUNCEMENT),
            new Projection(new SemanticQuery.RecentReviews(), new SemanticQuery.RecentReviews(),
                    new ContentText("sensitive-name", List.of("sensitive-detail"), true), null),
            new Projection(new SemanticQuery.ReviewPopup(), new SemanticQuery.ReviewPopup(), new ContentPopup(false), null),
            new Projection(new SemanticQuery.ReviewAcademyScope(), new SemanticQuery.ReviewAcademyScope(),
                    new ContentPolicy(ContentPolicyCode.ACADEMY_SCOPED_REVIEW_SETTINGS), null),
            new Projection(new SemanticQuery.ReviewAverageRating(), new SemanticQuery.ReviewAverageRating(),
                    new ContentPolicy(ContentPolicyCode.NO_STRUCTURED_RATING), null),
            new Projection(new SemanticQuery.ReviewDeleteGuard(), new SemanticQuery.ReviewDeleteGuard(),
                    new ContentPolicy(ContentPolicyCode.DELETE_REQUIRES_EXPLICIT_SELECTION), null),
            new Projection(new SemanticQuery.CurrentAccountDetails(SemanticQuery.AccountProjection.DISPLAY_NAME),
                    new SemanticQuery.CurrentAccountDetails(SemanticQuery.AccountProjection.DISPLAY_NAME),
                    new Identified("sensitive-name", "authenticated_account", List.of()), null),
            new Projection(new SemanticQuery.CurrentTenantBranding(SemanticQuery.BrandingProjection.LOGO),
                    new SemanticQuery.CurrentTenantBranding(SemanticQuery.BrandingProjection.LOGO),
                    new Identified("sensitive-name", "tenant_branding", List.of("sensitive-detail")), null),
            new Projection(new SemanticQuery.CurrentTenantIdentity(), new SemanticQuery.CurrentTenantIdentity(),
                    new Identified("sensitive-name", "tenant_identity", List.of("sensitive-detail")), null),
            new Projection(new SemanticQuery.SchedulePreview(3, 9, 30, "sensitive-detail"),
                    new SemanticQuery.SchedulePreview(null, null, null, null),
                    new Identified("매주 수요일", "weekly_reminder_preview", List.of("sensitive-detail")), null),
            new Projection(new SemanticQuery.InstructorClasses("sensitive-lookup"), new SemanticQuery.InstructorClasses(null),
                    new InstructorClassList(InstructorClassOutcome.FOUND, List.of("sensitive-name"), false), null),
            new Projection(new SemanticQuery.StudentClasses("sensitive-lookup"), new SemanticQuery.StudentClasses(null),
                    new StudentClassList(StudentClassOutcome.FOUND, List.of("sensitive-name"), false), null),
            new Projection(new SemanticQuery.WithdrawalsThisMonth(), new SemanticQuery.WithdrawalsThisMonth(),
                    new StudentWithdrawals(List.of(new WithdrawalRow(21L, "sensitive-name", Instant.EPOCH)),
                            Instant.EPOCH, true, false), null),
            new Projection(new SemanticQuery.UnenrolledActiveStudents(true), new SemanticQuery.UnenrolledActiveStudents(true),
                    new Students(List.of(new StudentRow(21L, "sensitive-name", true)), 1, 0, 0, 50, false, false), null),
            new Projection(new SemanticQuery.PurposeExam(target, SemanticQuery.ExamPurpose.EXAM_MANAGEMENT),
                    new SemanticQuery.PurposeExam(null, SemanticQuery.ExamPurpose.EXAM_MANAGEMENT),
                    new Identified("sensitive-name", "EXAM_MANAGEMENT", List.of()), Kind.EXAM),
            new Projection(new SemanticQuery.ExamGradeProjection(target, SemanticQuery.GradingType.ABSOLUTE, 5, 82, 100),
                    new SemanticQuery.ExamGradeProjection(null, null, null, null, null),
                    new ExamGradeEvidence(GradeOutcome.AVAILABLE, GradeMode.ABSOLUTE, 5, 100, null,
                            false, false, List.of(new GradeRow(82, 2, 1))), Kind.EXAM),
            new Projection(new SemanticQuery.ExamPassStatus(target, 80), new SemanticQuery.ExamPassStatus(null, null),
                    new ExamPassEvidence(PassOutcome.PASSED, 80, 75, 1), Kind.EXAM),
            new Projection(new SemanticQuery.OmrJobStatus(new SemanticQuery.Target("J111", false)), new SemanticQuery.OmrJobStatus(null),
                    new OmrJobEvidence(JobState.COMPLETED, 2, 2, 1, 1, 1), Kind.GRADING_JOB),
            new Projection(new SemanticQuery.ReportDownload(new SemanticQuery.Target("RJ111", false)),
                    new SemanticQuery.ReportDownload(null), new ReportDownloadEvidence(JobState.COMPLETED,
                            "/api/v1/exams/91/reports/jobs/111/download", Instant.EPOCH.plusSeconds(60)), Kind.REPORT_JOB));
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
        assertThat(turn.getEvidenceJson().findValue("values")).isNull();
        assertThat(turn.getEvidenceJson().findValue("downloadPath")).isNull();
        assertThat(turn.getAttemptToken()).isNull();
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


    private record ApprovalPreview(SemanticQuery query, Values values, String population,
            java.util.function.Function<OutputScope, Object> approval, Object expectedTarget) {}

    static java.util.stream.Stream<ApprovalPreview> writePreviews() {
        var staff = new StaffTerminationTarget(12L, 22L, 6L);
        var enrollment = new EnrollmentTarget(31L, 32L,
                new com.lumie.classroom.api.ClassEnrollmentApprovalService.ClassTarget(42L, 7L, "A반"));
        var report = new ReportTarget(51L, "a".repeat(64));
        var date = java.time.LocalDate.of(2026, 12, 3);
        var notice = new ClassCancellationNoticeTarget(42L, "A반", date, "휴강 안내", "휴강 일정을 알립니다.");
        return java.util.stream.Stream.of(
                new ApprovalPreview(new SemanticQuery.StaffTerminationPreview("가상 직원"),
                        new StaffTerminationEvidence(StaffTerminationOutcome.READY, "가상 직원", staff),
                        "staff_termination_preview", OutputScope::staffTerminationApproval, staff),
                new ApprovalPreview(new SemanticQuery.ClassEnrollmentPreview("가상 학생", "A반"),
                        new ClassEnrollmentEvidence(ClassEnrollmentOutcome.READY, "가상 학생", "A반", enrollment),
                        "class_enrollment_preview", OutputScope::classEnrollmentApproval, enrollment),
                new ApprovalPreview(new SemanticQuery.ReportGenerationPreview("기말고사"),
                        new ReportGenerationPreviewEvidence(ReportPreviewOutcome.READY, "기말고사", 2, report),
                        "report_generation_preview", OutputScope::reportPreviewApproval, report),
                new ApprovalPreview(new SemanticQuery.ClassCancellationNoticePreview("A반"),
                        new ClassCancellationNoticeEvidence(ClassCancellationNoticeOutcome.READY, "A반", date, notice),
                        "class_cancellation_notice_preview", OutputScope::classCancellationNoticeApproval, notice));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("writePreviews")
    void writeApprovalRequiresCompleteEvidenceAndBindsTheExactPreparedPlan(ApprovalPreview preview) {
        var planId = UUID.randomUUID();
        var evidenceId = UUID.randomUUID();
        var owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
        for (boolean complete : List.of(false, true)) {
            var turn = completed();
            var result = new Result(preview.query().metric(), preview.query(), preview.population(), List.of(),
                    preview.values(), owner, Instant.now(), complete);
            var doc = document("verified-preparation", List.of(planId),
                    List.of(new Evidence(evidenceId.toString(), planId, "read", 0, result)));
            store.write(turn, doc);
            store.compactCompleted(turn);
            var output = store.loadOutput(turn).orElseThrow().scopes().getFirst();
            if (complete) {
                var expected = switch (preview.expectedTarget()) {
                    case StaffTerminationTarget value -> new StaffTerminationApproval(evidenceId, planId, value);
                    case EnrollmentTarget value -> new ClassEnrollmentApproval(evidenceId, planId, value);
                    case ReportTarget value -> new ReportPreviewApproval(planId, value);
                    case ClassCancellationNoticeTarget value -> new ClassCancellationNoticeApproval(evidenceId, planId, value);
                    default -> throw new IllegalArgumentException("Unsupported preview target");
                };
                assertThat(preview.approval().apply(output)).isEqualTo(expected);
            } else {
                assertThat(preview.approval().apply(output)).isNull();
            }
            assertThat(turn.getEvidenceJson().findValue("values")).isNull();
            assertThat(output.authorization().stamp()).isEqualTo(owner.stamp());
        }
    }
}
