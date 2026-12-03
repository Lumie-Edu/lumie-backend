package com.lumie.ai.application.dto.response;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.exam.api.ExamChatbotService.GradeMode;
import com.lumie.exam.api.ExamChatbotService.GradeOutcome;
import com.lumie.exam.api.ExamChatbotService.GradeRow;
import com.lumie.exam.api.ExamChatbotService.JobState;
import com.lumie.exam.api.ExamChatbotService.PassOutcome;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Public Worker projections and private, immutable attempt/evidence snapshots. */
public final class SemanticExecution {
    private SemanticExecution() {}
    public record CanonicalReference(Kind kind,long id) {
        public CanonicalReference {
            java.util.Objects.requireNonNull(kind,"Resource kind is required");
            if (id<=0) throw new IllegalArgumentException("Canonical resource ID must be positive");
        }
        public static CanonicalReference from(Resource resource) { return new CanonicalReference(resource.kind(),resource.id()); }
    }
    public record AccessScope(long tenantId,long actorId,String role,List<Long> classIds,List<Long> studentIds,boolean complete) {
        public AccessScope { classIds=List.copyOf(classIds); studentIds=List.copyOf(studentIds); }
        public AuthorizationStamp stamp() { return new AuthorizationStamp(tenantId,actorId,role,classIds); }
        public boolean covers(AccessScope prior) {
            if (tenantId!=prior.tenantId || actorId!=prior.actorId) return false;
            if (role.equals("OWNER") || role.equals("MANAGER")) return true;
            return role.equals("INSTRUCTOR") && prior.role.equals("INSTRUCTOR")
                    && classIds.containsAll(prior.classIds) && studentIds.containsAll(prior.studentIds);
        }
    }
    @JsonTypeInfo(use=JsonTypeInfo.Id.NAME,property="kind")
    @JsonSubTypes({@JsonSubTypes.Type(value=Count.class,name="count"),@JsonSubTypes.Type(value=Students.class,name="students"),
            @JsonSubTypes.Type(value=StudentWithdrawals.class,name="student_withdrawals"),
            @JsonSubTypes.Type(value=StaffOnLeaveNames.class,name="staff_on_leave_names"),
            @JsonSubTypes.Type(value=StaffTerminationEvidence.class,name="staff_termination_preview"),
            @JsonSubTypes.Type(value=StaffActivationEvidence.class,name="staff_activation"),
            @JsonSubTypes.Type(value=ClassInstructorEvidence.class,name="class_instructor"),
            @JsonSubTypes.Type(value=InstructorClassList.class,name="instructor_class_list"),
            @JsonSubTypes.Type(value=StudentClassList.class,name="student_class_list"),
            @JsonSubTypes.Type(value=ClassEnrollmentEvidence.class,name="class_enrollment_preview"),
            @JsonSubTypes.Type(value=ClassRemovalAnnouncementEvidence.class,name="class_removal_announcement_impact"),
            @JsonSubTypes.Type(value=AnnouncementGroupsEvidence.class,name="announcement_groups"),
            @JsonSubTypes.Type(value=AnnouncementTargetNamesEvidence.class,name="announcement_target_names"),
            @JsonSubTypes.Type(value=ClassAnnouncementsLastWeekEvidence.class,name="class_announcements_last_week"),
            @JsonSubTypes.Type(value=QuestionAuthorEvidence.class,name="question_author_check"),
            @JsonSubTypes.Type(value=ClassCancellationNoticeEvidence.class,name="class_cancellation_notice_preview"),
            @JsonSubTypes.Type(value=Identified.class,name="identified"),@JsonSubTypes.Type(value=ExamStats.class,name="exam_stats"),
            @JsonSubTypes.Type(value=AssignmentAtomicEvidence.class,name="assignment_atomic_read"),
            @JsonSubTypes.Type(value=AssignmentSubmissionRateEvidence.class,name="assignment_submission_rate"),
            @JsonSubTypes.Type(value=AssignmentUnsubmittedEvidence.class,name="assignment_unsubmitted"),
            @JsonSubTypes.Type(value=AssignmentRecipientHistoryEvidence.class,name="assignment_recipient_history"),
            @JsonSubTypes.Type(value=AssignmentRecipientEligibilityEvidence.class,name="assignment_recipient_eligibility"),
            @JsonSubTypes.Type(value=AssignmentUnsubmittedHistoryEvidence.class,name="assignment_unsubmitted_history"),
            @JsonSubTypes.Type(value=AssignmentScoreComparisonEvidence.class,name="assignment_score_comparison"),
            @JsonSubTypes.Type(value=SubmissionStats.class,name="submission_stats"),@JsonSubTypes.Type(value=StudentScores.class,name="student_scores"),
            @JsonSubTypes.Type(value=ContentAudience.class,name="content_audience"),
            @JsonSubTypes.Type(value=ContentQnaList.class,name="content_qna_list"),
            @JsonSubTypes.Type(value=ContentQnaStatus.class,name="content_qna_status"),
            @JsonSubTypes.Type(value=ContentText.class,name="content_text"),
            @JsonSubTypes.Type(value=ContentPopup.class,name="content_popup"),
            @JsonSubTypes.Type(value=ContentPolicy.class,name="content_policy"),
            @JsonSubTypes.Type(value=ExamGradeEvidence.class,name="exam_grade_projection"),
            @JsonSubTypes.Type(value=ExamRegistrationEvidence.class,name="exam_registration_check"),
            @JsonSubTypes.Type(value=ExamPassRateCoverageEvidence.class,name="exam_pass_rate_coverage"),
            @JsonSubTypes.Type(value=ExamQnaOverviewEvidence.class,name="exam_qna_overview"),
            @JsonSubTypes.Type(value=ClassGradeEvidence.class,name="class_grade_projection"),
            @JsonSubTypes.Type(value=ExamPassEvidence.class,name="exam_pass_status"),
            @JsonSubTypes.Type(value=OmrJobEvidence.class,name="omr_job_status"),
            @JsonSubTypes.Type(value=ReportGenerationPreviewEvidence.class,name="report_generation_preview"),
            @JsonSubTypes.Type(value=ReportDownloadEvidence.class,name="report_download")})
    public sealed interface Values permits Count,Students,StudentWithdrawals,StaffTerminationEvidence,StaffActivationEvidence,StaffOnLeaveNames,InstructorClassList,StudentClassList,ClassEnrollmentEvidence,ClassRemovalAnnouncementEvidence,AnnouncementGroupsEvidence,AnnouncementTargetNamesEvidence,ClassAnnouncementsLastWeekEvidence,QuestionAuthorEvidence,ClassCancellationNoticeEvidence,ClassInstructorEvidence,Identified,ExamStats,AssignmentAtomicEvidence,AssignmentSubmissionRateEvidence,AssignmentUnsubmittedEvidence,AssignmentRecipientHistoryEvidence,AssignmentRecipientEligibilityEvidence,AssignmentUnsubmittedHistoryEvidence,AssignmentScoreComparisonEvidence,SubmissionStats,StudentScores,
            ContentAudience,ContentQnaList,ContentQnaStatus,ContentText,ContentPopup,ContentPolicy,
            ExamGradeEvidence,ExamRegistrationEvidence,ExamPassRateCoverageEvidence,ExamQnaOverviewEvidence,ClassGradeEvidence,ExamPassEvidence,OmrJobEvidence,ReportGenerationPreviewEvidence,ReportDownloadEvidence {}
    public enum AssignmentAtomicOutcome { FOUND, NOT_AVAILABLE, NO_HISTORY, NO_SCORE }
    public record AssignmentAtomicEvidence(AssignmentAtomicOutcome outcome, Long recipientCount, Long submittedCount,
            Double percentage, Long unsubmittedCount, Integer score, Long examResultId) implements Values {}
    public enum AssignmentRateOutcome { FOUND, NOT_FOUND, AMBIGUOUS }
    public record AssignmentSubmissionRateEvidence(AssignmentRateOutcome outcome, String assignmentName,
            long recipientCount, long submittedCount) implements Values {}

    public enum AssignmentScoreComparisonOutcome { VERIFIED, UNVERIFIED_LINK, MISSING_ASSIGNMENT, NOT_FOUND, AMBIGUOUS }

    public record AssignmentScoreComparisonEvidence(AssignmentScoreComparisonOutcome outcome,
            @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS) String assignmentName,
            String studentName,
            @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS) Integer assignmentScore,
            @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS) Integer officialExamScore) implements Values {}

    public enum AssignmentUnsubmittedHistoryOutcome { FOUND, MISSING_TIME, NO_HISTORY, NOT_FOUND, AMBIGUOUS }
    public record AssignmentUnsubmittedHistoryEvidence(AssignmentUnsubmittedHistoryOutcome outcome, String assignmentName,
            @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS) Instant asOf, List<String> studentNames,
            long namesUnavailable, boolean truncated) implements Values {
        public AssignmentUnsubmittedHistoryEvidence { studentNames = List.copyOf(studentNames); }
    }

    public enum AssignmentEligibilityOutcome { FOUND, MISSING_ASSIGNMENT, NOT_FOUND, AMBIGUOUS }
    public record AssignmentRecipientEligibilityEvidence(AssignmentEligibilityOutcome outcome,
            @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS) String assignmentName,
            String studentName, String className, boolean currentMember, boolean storedRecipient) implements Values {}

    public enum AssignmentRecipientOutcome { FOUND, NOT_FOUND, AMBIGUOUS }
    public record AssignmentRecipientHistoryEvidence(AssignmentRecipientOutcome outcome, String assignmentName,
            String studentName, boolean storedRecipient, boolean hasClassTargets,
            com.lumie.classroom.api.ClassService.MembershipState membership) implements Values {}

    public record AssignmentUnsubmittedEvidence(AssignmentRateOutcome outcome, String assignmentName,
            long unsubmittedCount, List<String> studentNames, long namesUnavailable, boolean truncated) implements Values {
        public AssignmentUnsubmittedEvidence { studentNames = List.copyOf(studentNames); }
    }

    public enum ExamPassRateCoverageOutcome { AVAILABLE, NOT_PASS_FAIL, NO_THRESHOLD, NO_RESULTS, NOT_FOUND, AMBIGUOUS }
    public record ExamPassRateCoverageEvidence(ExamPassRateCoverageOutcome outcome, String examName,
            long resultCount, long passingCount) implements Values {}

    public enum ExamOverviewOutcome { AVAILABLE, NO_RESULTS, NOT_FOUND, AMBIGUOUS }
    public record ExamQnaOverviewEvidence(ExamOverviewOutcome examOutcome, String examName,
            long officialResultCount, @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS)
            java.math.BigDecimal averageScore, long unansweredQnaCount) implements Values {}

    public enum ClassGradeOutcome { AVAILABLE, EXAM_NOT_FOUND, CLASS_NOT_FOUND, AMBIGUOUS, NOT_GRADED }
    public record ClassGradeEvidence(ClassGradeOutcome outcome, String examName, String className, int scale,
            boolean hypothetical, boolean truncated, List<GradeRow> rows) implements Values {
        public ClassGradeEvidence { rows = List.copyOf(rows); }
    }

    public enum ExamRegistrationOutcome { FOUND, NOT_FOUND, AMBIGUOUS }

    public record ExamRegistrationEvidence(ExamRegistrationOutcome outcome, String examName, long registeredButUnlinked,
            long noRegistrationMatch, long uncertain, boolean truncated) implements Values {}

    public record ExamGradeEvidence(GradeOutcome outcome, GradeMode mode, Integer scale, Integer maximumScore,
            Integer betterGradeMinimum, boolean hypothetical, boolean truncated, List<GradeRow> rows) implements Values {
        public ExamGradeEvidence { rows = List.copyOf(rows); }
    }
    public record ExamPassEvidence(PassOutcome outcome, int score, Integer threshold, long matchingResultCount) implements Values {}
    public record OmrJobEvidence(JobState state, int total, int processed, int succeeded, int failed, int saved) implements Values {}
    public enum ReportPreviewOutcome { READY, NOT_FOUND, AMBIGUOUS, NO_STUDENTS, LIMIT_EXCEEDED }
    public record ReportTarget(long examId, String studentFingerprint) {}
    public record ReportPreviewApproval(UUID planId, ReportTarget target) {}
    public record ReportGenerationPreviewEvidence(ReportPreviewOutcome outcome, String examName, int studentCount,
            @Schema(hidden = true) @JsonInclude(JsonInclude.Include.NON_NULL) ReportTarget target) implements Values {}

    public record ReportDownloadEvidence(JobState state, String downloadPath, Instant expiresAt) implements Values {}
    public record Count(long count) implements Values {
        public Count { if (count<0) throw new IllegalArgumentException("Negative population count"); }
    }
    public record StudentRow(Long id,String studentName,
            @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS) Boolean isActive) {}
    public record Students(List<StudentRow> students,long totalCount,int firstPage,int lastPage,int pageSize,
            boolean hasMore,boolean truncated) implements Values {
        public Students { students=List.copyOf(students); }
    }
    public record WithdrawalRow(Long studentId, String studentName, Instant withdrawnAt) {}
    public record StudentWithdrawals(List<WithdrawalRow> withdrawals, Instant coveredFrom,
            boolean fullMonthCovered, boolean truncated) implements Values {
        public StudentWithdrawals { withdrawals = List.copyOf(withdrawals); }
    }
    public enum StaffTerminationOutcome { READY, NOT_FOUND, AMBIGUOUS, INACTIVE, FORBIDDEN }
    public record StaffTerminationTarget(long staffId, long accountId, long staffVersion) {
        public StaffTerminationTarget {
            if (staffId < 1 || accountId < 1 || staffVersion < 0) throw new IllegalArgumentException("Invalid staff target");
        }
    }
    public record StaffTerminationApproval(UUID previewId, UUID planId, StaffTerminationTarget target) {
        public StaffTerminationApproval {
            java.util.Objects.requireNonNull(previewId);
            java.util.Objects.requireNonNull(planId);
            java.util.Objects.requireNonNull(target);
        }
    }
    public record StaffTerminationEvidence(StaffTerminationOutcome outcome, String staffName,
            @Schema(hidden = true) @JsonInclude(JsonInclude.Include.NON_NULL) StaffTerminationTarget target) implements Values {}

    public enum ClassCancellationNoticeOutcome { READY, NOT_FOUND, AMBIGUOUS }

    public record ClassCancellationNoticeTarget(long classId, String className, java.time.LocalDate cancellationDate,
            String title, String content) {}

    public record ClassCancellationNoticeApproval(UUID previewId, UUID planId, ClassCancellationNoticeTarget target) {}

    public record ClassCancellationNoticeEvidence(ClassCancellationNoticeOutcome outcome, String className,
            @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS) java.time.LocalDate cancellationDate,
            @Schema(hidden = true) @JsonInclude(JsonInclude.Include.NON_NULL) ClassCancellationNoticeTarget target) implements Values {}

    public enum QuestionAuthorOutcome { FOUND, UNAVAILABLE, NOT_FOUND, AMBIGUOUS }
    public record QuestionAuthorEvidence(QuestionAuthorOutcome outcome, String questionTitle,
            @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS) String authorName) implements Values {}

    public enum AnnouncementTargetsOutcome { ALL, TARGETED, NOT_FOUND, AMBIGUOUS }
    public record AnnouncementTargetNamesEvidence(AnnouncementTargetsOutcome outcome, String announcementName,
            long classCount, List<String> classNames, long unresolvedClassCount) implements Values {
        public AnnouncementTargetNamesEvidence { classNames = List.copyOf(classNames); }
    }

    public record ClassAnnouncementsLastWeekEvidence(AnnouncementGroupsOutcome outcome, String className,
            java.time.LocalDate fromDate, java.time.LocalDate untilDate, List<String> titles, boolean truncated) implements Values {
        public ClassAnnouncementsLastWeekEvidence { titles = List.copyOf(titles); }
    }

    public enum AnnouncementGroupsOutcome { FOUND, NOT_FOUND, AMBIGUOUS }

    public record AnnouncementGroupsEvidence(AnnouncementGroupsOutcome outcome, String className,
            List<String> academyTitles, List<String> classTitles, boolean academyTruncated,
            boolean classTruncated) implements Values {
        public AnnouncementGroupsEvidence {
            academyTitles = List.copyOf(academyTitles);
            classTitles = List.copyOf(classTitles);
        }
    }

    public enum ClassRemovalOutcome { FOUND, NOT_FOUND, AMBIGUOUS }
    public record ClassRemovalAnnouncementEvidence(ClassRemovalOutcome outcome, String className,
            long losingAllTargets, long keepingOtherTargets) implements Values {}

    public enum ClassEnrollmentOutcome { READY, STUDENT_NOT_FOUND, CLASS_NOT_FOUND, AMBIGUOUS, ALREADY_REGISTERED }

    public record EnrollmentTarget(long accountId, long studentId,
            com.lumie.classroom.api.ClassEnrollmentApprovalService.ClassTarget classroom) {
        public EnrollmentTarget {
            if (accountId < 1 || studentId < 1) throw new IllegalArgumentException("Invalid student account link");
            java.util.Objects.requireNonNull(classroom);
        }
    }

    public record ClassEnrollmentApproval(UUID previewId, UUID planId, EnrollmentTarget target) {
        public ClassEnrollmentApproval {
            java.util.Objects.requireNonNull(previewId);
            java.util.Objects.requireNonNull(planId);
            java.util.Objects.requireNonNull(target);
        }
    }

    public record ClassEnrollmentEvidence(ClassEnrollmentOutcome outcome,
            @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS) String studentName,
            @Schema(nullable = true) @JsonInclude(JsonInclude.Include.ALWAYS) String className,
            @Schema(hidden = true) @JsonInclude(JsonInclude.Include.NON_NULL) EnrollmentTarget target) implements Values {}

    public enum StaffActivationOutcome { ACTIVE, INACTIVE, NOT_FOUND, AMBIGUOUS }
    public record StaffActivationEvidence(StaffActivationOutcome outcome) implements Values {}
    public record StaffOnLeaveNames(List<String> names, int missingNames, boolean truncated) implements Values {
        public StaffOnLeaveNames {
            names = List.copyOf(names);
            if (missingNames < 0) throw new IllegalArgumentException("Invalid missing name count");
        }
    }
    public enum ClassInstructorOutcome { FOUND, CLASS_NOT_FOUND, AMBIGUOUS, UNASSIGNED, NAME_UNAVAILABLE }
    public record ClassInstructorEvidence(ClassInstructorOutcome outcome, String name) implements Values {}
    public enum InstructorClassOutcome { FOUND, NOT_FOUND, AMBIGUOUS }
    public record InstructorClassList(InstructorClassOutcome outcome, List<String> classNames,
                                      boolean truncated) implements Values {
        public InstructorClassList { classNames = List.copyOf(classNames); }
    }
    public enum StudentClassOutcome { FOUND, NOT_FOUND, AMBIGUOUS }
    public record StudentClassList(StudentClassOutcome outcome, List<String> classNames,
            boolean truncated) implements Values {
        public StudentClassList { classNames = List.copyOf(classNames); }
    }
    public record Identified(String name,String category,List<String> details) implements Values {
        public Identified { details=List.copyOf(details); }
    }
    public record ScoreBand(String range,int count,double percentage) {}
    public record ExamStats(long resultCount,Double averageScore,List<ScoreBand> scoreBands) implements Values {
        public ExamStats {
            scoreBands=List.copyOf(scoreBands);
            if (resultCount<0 || (resultCount==0)!=(averageScore==null)
                    || (averageScore!=null && !Double.isFinite(averageScore))
                    || scoreBands.stream().mapToLong(ScoreBand::count).sum()!=resultCount) throw new IllegalArgumentException("Invalid exam aggregate");
        }
    }
    public record SubmissionStats(long recipientCount,long submittedCount,Double percentage,List<StudentRow> unsubmitted) implements Values {
        public SubmissionStats {
            unsubmitted=List.copyOf(unsubmitted);
            if (recipientCount<0 || submittedCount<0 || submittedCount>recipientCount || (recipientCount==0)!=(percentage==null)
                    || (percentage!=null && (!Double.isFinite(percentage) || Math.abs(percentage-submittedCount*100.0/recipientCount)>0.000001))
                    || unsubmitted.size()>recipientCount-submittedCount) throw new IllegalArgumentException("Invalid submission aggregate");
        }
    }
    public record ScoreRow(Long examId,String examName,int score,Integer grade,Boolean passed,String category,String asOf) {}
    public record StudentScores(Long studentId,String studentName,List<ScoreRow> scores,long totalCount,boolean hasMore,boolean truncated) implements Values {
        public StudentScores { scores=List.copyOf(scores); }
    }
    public record ContentAudience(String audienceScope, long targetedClassCount) implements Values {
        public ContentAudience {
            if (!List.of("ALL", "TARGETED").contains(audienceScope) || targetedClassCount<0
                    || ("ALL".equals(audienceScope) && targetedClassCount!=0)) {
                throw new IllegalArgumentException("Invalid announcement audience");
            }
        }
    }
    public record ContentQnaList(List<String> titles, long totalCount) implements Values {
        public ContentQnaList {
            titles=List.copyOf(titles);
            if (totalCount<titles.size()) throw new IllegalArgumentException("Invalid Q&A result size");
        }
    }
    public record ContentQnaStatus(boolean answered, long studentComments, long staffComments) implements Values {
        public ContentQnaStatus {
            if (studentComments<0 || staffComments<0) throw new IllegalArgumentException("Invalid comment counts");
        }
    }
    public record ContentText(String title, List<String> excerpts, boolean truncated) implements Values {
        public ContentText { excerpts=List.copyOf(excerpts); }
    }
    public record ContentPopup(Boolean enabled) implements Values {}
    public enum ContentPolicyCode {
        LEGACY_LABEL, NO_CATEGORY_TAXONOMY, NO_STRUCTURED_RATING, DELETE_REQUIRES_EXPLICIT_SELECTION, ACADEMY_SCOPED_REVIEW_SETTINGS
    }
    public record ContentPolicy(ContentPolicyCode code) implements Values {
        public ContentPolicy { java.util.Objects.requireNonNull(code); }
    }
    public enum Resolution { READY, MISSING, SELECTION, NOT_FOUND, LIMITED, EXHAUSTED }
    public record Material(Resolution resolution,String population,List<Binding> resources,PendingSlot slot,List<Choice> choices) {
        public Material { resources=List.copyOf(resources); choices=List.copyOf(choices); }
        public static Material ready(String population,List<Binding> resources) { return new Material(Resolution.READY,population,resources,null,List.of()); }
        public static Material missing(PendingSlot slot) { return new Material(Resolution.MISSING,null,List.of(),slot,List.of()); }
        public static Material notFound(PendingSlot slot) { return new Material(Resolution.NOT_FOUND,null,List.of(),slot,List.of()); }
        public static Material selection(PendingSlot slot,List<Choice> choices) { return new Material(Resolution.SELECTION,null,List.of(),slot,choices); }
        public static Material limited(PendingSlot slot) { return new Material(Resolution.LIMITED,null,List.of(),slot,List.of()); }
    }
    public record Notice(int taskIndex,Resolution resolution,PendingSlot slot,List<Choice> choices,AccessScope authorization,SemanticQuery query) {
        public Notice { choices=List.copyOf(choices); }
    }
    public record ChoiceView(String handle,String name,List<String> classNames) {
        public ChoiceView { classNames=List.copyOf(classNames); }
    }
    public record Result(String metric,SemanticQuery query,String population,List<Binding> resources,
            Values values,AccessScope authorization,Instant asOf,boolean complete) {
        public Result { resources=List.copyOf(resources); }
        /** A student identity may disclose class labels only with their authorization footprint. */
        public boolean hasVerifiedStudentDisclosure() {
            return authorization!=null && values instanceof Identified identity
                    && (identity.details().isEmpty() || !authorization.classIds().isEmpty());
        }
    }
    public record Evidence(String evidenceId,UUID planId,String lookupId,int taskIndex,Result result) {}
    public record Document(int semanticVersion,int generation,String tokenDigest,UUID taskId,long contextVersion,
            String prepareFingerprint,List<UUID> planIds,List<Evidence> evidence,String completionId,String completionFingerprint,List<Notice> notices,
            @JsonInclude(JsonInclude.Include.NON_NULL) SemanticConversationState preparedState) {
        public Document { planIds=List.copyOf(planIds); evidence=List.copyOf(evidence); notices=List.copyOf(notices); }

        public Document(int semanticVersion, int generation, String tokenDigest, UUID taskId, long contextVersion,
                String prepareFingerprint, List<UUID> planIds, List<Evidence> evidence, String completionId,
                String completionFingerprint, List<Notice> notices) {
            this(semanticVersion, generation, tokenDigest, taskId, contextVersion, prepareFingerprint, planIds,
                    evidence, completionId, completionFingerprint, notices, null);
        }

        public Document withEvidence(List<Evidence> newEvidence) {
            return new Document(semanticVersion, generation, tokenDigest, taskId, contextVersion,
                    prepareFingerprint, planIds, newEvidence, completionId, completionFingerprint, notices,
                    preparedState);
        }
    }
    public enum CompletionKind { READ, NO_READ }
    public record OutputScope(SemanticQuery query,String population,List<CanonicalReference> references,
            AccessScope authorization,Instant asOf,boolean complete,Integer disclosureVersion,
            @JsonInclude(JsonInclude.Include.NON_NULL) StaffTerminationApproval staffTerminationApproval,
            @JsonInclude(JsonInclude.Include.NON_NULL) ClassEnrollmentApproval classEnrollmentApproval,
            @JsonInclude(JsonInclude.Include.NON_NULL) ReportPreviewApproval reportPreviewApproval,
            @JsonInclude(JsonInclude.Include.NON_NULL) ClassCancellationNoticeApproval classCancellationNoticeApproval) {
        public OutputScope {
            disclosureVersion=disclosureVersion==null?1:disclosureVersion;
            if (disclosureVersion!=1 && disclosureVersion!=2) throw new IllegalArgumentException("Unknown disclosure provenance version");
            java.util.Objects.requireNonNull(query);java.util.Objects.requireNonNull(authorization);java.util.Objects.requireNonNull(asOf);
            if (population==null || population.isBlank()) throw new IllegalArgumentException("Output population is required");
            references=List.copyOf(references);
        }
        public OutputScope(SemanticQuery query,String population,List<CanonicalReference> references,
                AccessScope authorization,Instant asOf,boolean complete,Integer disclosureVersion,
                StaffTerminationApproval staffTerminationApproval) {
            this(query,population,references,authorization,asOf,complete,disclosureVersion,staffTerminationApproval,null,null,null);
        }
        public OutputScope(SemanticQuery query,String population,List<CanonicalReference> references,
                AccessScope authorization,Instant asOf,boolean complete,Integer disclosureVersion) {
            this(query,population,references,authorization,asOf,complete,disclosureVersion,null,null,null,null);
        }
        public OutputScope(SemanticQuery query,String population,List<CanonicalReference> references,AccessScope authorization,Instant asOf,boolean complete) {
            this(query,population,references,authorization,asOf,complete,2);
        }
    }
    public record OutputNotice(SemanticQuery query,List<CanonicalReference> references,AccessScope authorization) {
        public OutputNotice {
            references=List.copyOf(references);java.util.Objects.requireNonNull(authorization);
            if (!references.isEmpty() && query==null) throw new IllegalArgumentException("Candidate authorization requires a query type");
        }
    }
    public record OutputDocument(int semanticVersion,String documentType,int generation,String tokenDigest,
            CompletionKind completionKind,String completionId,String completionFingerprint,
            List<OutputScope> scopes,List<OutputNotice> notices) {
        public OutputDocument {
            scopes=List.copyOf(scopes);notices=List.copyOf(notices);java.util.Objects.requireNonNull(completionKind);
            if (semanticVersion!=2 || !"output_authorization".equals(documentType) || generation<1
                    || tokenDigest==null || !tokenDigest.matches("[0-9a-f]{64}")
                    || completionId==null || completionId.isBlank()
                    || completionFingerprint==null || !completionFingerprint.matches("[0-9a-f]{64}")
                    || scopes.size()>2 || notices.size()>2
                    || (completionKind==CompletionKind.NO_READ && (!scopes.isEmpty() || !notices.isEmpty()))) {
                throw new IllegalArgumentException("Invalid final output authorization document");
            }
        }
    }
    public record PlanView(UUID id,int taskIndex,SemanticQuery query,String population) {}
    public record Prepared(String status,long contextVersion,UUID taskId,List<PlanView> plans,List<ChoiceView> choices) {
        public Prepared { plans=List.copyOf(plans); choices=List.copyOf(choices); }
    }
    public record EvidenceView(String evidenceId,UUID planId,String metric,String outcome,String completeness,
            String population,SemanticQuery appliedQuery,Values values,Instant asOf) {}
    public record TargetHint(int taskIndex,Slot slot,int ordinal,String name,List<String> disambiguators) {
        public TargetHint { disambiguators=List.copyOf(disambiguators); }
    }
    public interface ContextV2 {}
    public interface ContextV3 extends ContextV2 {}
    public record ModelContext(int semanticVersion,long contextVersion,Phase phase,
            com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope scopeMention,
            List<SemanticQuery> activeTask,List<TargetHint> selectedTargets,List<PendingSlot> pendingSlots,
            List<ChoiceView> choices,boolean selectionApplied,boolean reconfirm,
            @com.fasterxml.jackson.annotation.JsonView(ContextV3.class)
            @io.swagger.v3.oas.annotations.media.Schema(nullable=true,description="Context projection v3 only: current authorized candidate slot; null when no choices are offered.")
            PendingSlot choiceSlot,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            com.lumie.ai.application.dto.request.SemanticPendingField pendingField) {
        public ModelContext(int semanticVersion,long contextVersion,Phase phase,
                com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope scopeMention,
                List<SemanticQuery> activeTask,List<TargetHint> selectedTargets,List<PendingSlot> pendingSlots,
                List<ChoiceView> choices,boolean selectionApplied,boolean reconfirm) {
            this(semanticVersion,contextVersion,phase,scopeMention,activeTask,selectedTargets,pendingSlots,choices,selectionApplied,reconfirm,null);
        }
        public ModelContext(int semanticVersion,long contextVersion,Phase phase,
                com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope scopeMention,
                List<SemanticQuery> activeTask,List<TargetHint> selectedTargets,List<PendingSlot> pendingSlots,
                List<ChoiceView> choices,boolean selectionApplied,boolean reconfirm,PendingSlot choiceSlot) {
            this(semanticVersion,contextVersion,phase,scopeMention,activeTask,selectedTargets,pendingSlots,
                    choices,selectionApplied,reconfirm,choiceSlot,null);
        }
        public ModelContext {
            activeTask=List.copyOf(activeTask); selectedTargets=List.copyOf(selectedTargets);
            pendingSlots=List.copyOf(pendingSlots); choices=List.copyOf(choices);
        }
    }
    public enum TaskReadDisposition {
        @JsonProperty("available") AVAILABLE,
        @JsonProperty("reconfirm") RECONFIRM,
        @JsonProperty("restricted") RESTRICTED
    }
    /** Transport metadata; disposition is never part of the model-visible context. */
    public record ClaimProjection(ModelContext context,TaskReadDisposition taskReadDisposition) {
        public ClaimProjection {
            java.util.Objects.requireNonNull(context);java.util.Objects.requireNonNull(taskReadDisposition);
        }
    }
    public record ClaimView(String claimStatus,String attemptToken,String message,ModelContext context,
            @io.swagger.v3.oas.annotations.media.Schema(nullable=true,description="Required for claimed turns; null for unclaimed turns. Transport metadata excluded from ModelContext.")
            TaskReadDisposition taskReadDisposition) {
        public ClaimView {
            if ("claimed".equals(claimStatus)) {
                java.util.Objects.requireNonNull(context);java.util.Objects.requireNonNull(taskReadDisposition);
            } else if (taskReadDisposition!=null) throw new IllegalArgumentException("Unclaimed turn cannot expose task disposition");
        }
    }
    public record Receipt(String status,Long turnId,String turnStatus) {}
    public record IdentityHint(com.lumie.ai.application.dto.request.SemanticTurnRequests.IdentityKind kind,String text,List<String> names,boolean complete) {
        public IdentityHint { names=List.copyOf(names); }
    }
    public record IdentityHintsView(long contextVersion,List<IdentityHint> hints) {
        public IdentityHintsView { hints=List.copyOf(hints); }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Answer(int semanticVersion,String templateCode,String text,String scope,Instant asOf,Long count,
                         List<StudentRow> items,List<ChoiceView> choices,List<ChatbotVisual> visuals) {
        public Answer(int semanticVersion,String templateCode,String text,String scope,Instant asOf,Long count,
                      List<StudentRow> items,List<ChoiceView> choices) {
            this(semanticVersion,templateCode,text,scope,asOf,count,items,choices,null);
        }

        public Answer {
            if (items!=null) items=List.copyOf(items);
            if (choices!=null) choices=List.copyOf(choices);
            visuals=visuals==null || visuals.isEmpty() ? null : List.copyOf(visuals);
        }
    }
}
