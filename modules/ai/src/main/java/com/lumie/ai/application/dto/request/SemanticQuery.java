package com.lumie.ai.application.dto.request;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.lumie.ai.domain.vo.WeeklyAssistantReminder;
import java.util.List;

/** Unresolved, typed read semantics. No tenant, actor or canonical IDs are accepted. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "metric")
@JsonSubTypes({
    @JsonSubTypes.Type(value = SemanticQuery.ScheduleInputDraft.class, name = "ai.schedule_inputs"),
    @JsonSubTypes.Type(value = SemanticQuery.SchedulePreview.class, name = "ai.schedule_preview"),
    @JsonSubTypes.Type(value = SemanticQuery.SchedulePolicy.class, name = "ai.schedule_policy"),
    @JsonSubTypes.Type(value = SemanticQuery.SummaryScopeRequirements.class, name = "ai.summary_scope_requirements"),
    @JsonSubTypes.Type(value = SemanticQuery.WeeklyAnalysisRequirements.class, name = "ai.weekly_analysis_requirements"),
    @JsonSubTypes.Type(value = SemanticQuery.CurrentAccountDetails.class, name = "auth.current_account"),
    @JsonSubTypes.Type(value = SemanticQuery.CurrentTenantIdentity.class, name = "tenants.current_identity"),
    @JsonSubTypes.Type(value = SemanticQuery.CurrentTenantBranding.class, name = "tenants.current_branding"),
    @JsonSubTypes.Type(value = SemanticQuery.TenantRenameGuard.class, name = "tenants.rename_guard"),
    @JsonSubTypes.Type(value = SemanticQuery.TenantDeletionGuard.class, name = "tenants.deletion_guard"),
    @JsonSubTypes.Type(value = SemanticQuery.AnnouncementAudience.class, name = "content.announcement_audience"),
    @JsonSubTypes.Type(value = SemanticQuery.AnnouncementReaderCount.class, name = "content.announcement_reader_count"),
    @JsonSubTypes.Type(value = SemanticQuery.QnaUnanswered.class, name = "content.qna_unanswered"),
    @JsonSubTypes.Type(value = SemanticQuery.QnaAnswerStatus.class, name = "content.qna_answer_status"),
    @JsonSubTypes.Type(value = SemanticQuery.QnaSummary.class, name = "content.qna_summary"),
    @JsonSubTypes.Type(value = SemanticQuery.QuestionAuthorCheck.class, name = "content.question_author_check"),
    @JsonSubTypes.Type(value = SemanticQuery.QnaCategory.class, name = "content.qna_category"),
    @JsonSubTypes.Type(value = SemanticQuery.RecentReviews.class, name = "content.reviews_recent"),
    @JsonSubTypes.Type(value = SemanticQuery.ReviewPopup.class, name = "content.review_popup"),
    @JsonSubTypes.Type(value = SemanticQuery.ReviewAcademyScope.class, name = "content.review_academy_scope"),
    @JsonSubTypes.Type(value = SemanticQuery.ReviewAverageRating.class, name = "content.review_average_rating"),
    @JsonSubTypes.Type(value = SemanticQuery.ReviewDeleteGuard.class, name = "content.review_delete_guard"),
    @JsonSubTypes.Type(value = SemanticQuery.AnnouncementDraft.class, name = "content.announcement_draft"),
    @JsonSubTypes.Type(value = SemanticQuery.ActiveCount.class, name = "students.active_count"),
    @JsonSubTypes.Type(value = SemanticQuery.StaffOnLeave.class, name = "staff.on_leave"),
    @JsonSubTypes.Type(value = SemanticQuery.StaffTerminationPreview.class, name = "staff.termination_preview"),
    @JsonSubTypes.Type(value = SemanticQuery.StaffActivation.class, name = "staff.activation"),
    @JsonSubTypes.Type(value = SemanticQuery.ActiveStaffCount.class, name = "staff.active_count"),
    @JsonSubTypes.Type(value = SemanticQuery.ActiveList.class, name = "students.active_list"),
    @JsonSubTypes.Type(value = SemanticQuery.UnenrolledActiveStudents.class, name = "students.unenrolled_active"),
    @JsonSubTypes.Type(value = SemanticQuery.WithdrawalsThisMonth.class, name = "students.withdrawals_this_month"),
    @JsonSubTypes.Type(value = SemanticQuery.ClassInstructor.class, name = "classes.current_instructor"),
    @JsonSubTypes.Type(value = SemanticQuery.InstructorClasses.class, name = "classes.by_instructor"),
    @JsonSubTypes.Type(value = SemanticQuery.StudentClasses.class, name = "classes.by_student"),
    @JsonSubTypes.Type(value = SemanticQuery.ClassEnrollmentPreview.class, name = "classes.enrollment_preview"),
    @JsonSubTypes.Type(value = SemanticQuery.ClassRemovalAnnouncementImpact.class, name = "content.class_removal_announcement_impact"),
    @JsonSubTypes.Type(value = SemanticQuery.AnnouncementGroups.class, name = "content.announcement_groups"),
    @JsonSubTypes.Type(value = SemanticQuery.AnnouncementTargetNames.class, name = "content.announcement_target_names"),
    @JsonSubTypes.Type(value = SemanticQuery.ClassAnnouncementsLastWeek.class, name = "content.class_announcements_last_week"),
    @JsonSubTypes.Type(value = SemanticQuery.ClassCancellationNoticePreview.class, name = "content.class_cancellation_notice_preview"),
    @JsonSubTypes.Type(value = SemanticQuery.ClassMembers.class, name = "classes.members"),
    @JsonSubTypes.Type(value = SemanticQuery.DistinctStudents.class, name = "classes.distinct_student_count"),
    @JsonSubTypes.Type(value = SemanticQuery.FindStudent.class, name = "students.find"),
    @JsonSubTypes.Type(value = SemanticQuery.StudentScores.class, name = "students.exam_scores"),
    @JsonSubTypes.Type(value = SemanticQuery.FindExam.class, name = "exams.find"),
    @JsonSubTypes.Type(value = SemanticQuery.PurposeExam.class, name = "exams.find_by_purpose"),
    @JsonSubTypes.Type(value = SemanticQuery.ExamRegistrationCheck.class, name = "exams.registration_check"),
    @JsonSubTypes.Type(value = SemanticQuery.ExamPassRateCoverage.class, name = "exams.pass_rate_coverage"),
    @JsonSubTypes.Type(value = SemanticQuery.ExamAndQnaOverview.class, name = "ai.exam_qna_overview"),
    @JsonSubTypes.Type(value = SemanticQuery.RelativeClassGradeProjection.class, name = "exams.class_grade_projection"),
    @JsonSubTypes.Type(value = SemanticQuery.ExamGradeProjection.class, name = "exams.grade_projection"),
    @JsonSubTypes.Type(value = SemanticQuery.ExamPassStatus.class, name = "exams.pass_status"),
    @JsonSubTypes.Type(value = SemanticQuery.OmrJobStatus.class, name = "exams.omr_job_status"),
    @JsonSubTypes.Type(value = SemanticQuery.OmrDuplicatePolicy.class, name = "exams.omr_duplicate_policy"),
    @JsonSubTypes.Type(value = SemanticQuery.OmrIdentityLinkPolicy.class, name = "exams.omr_identity_link_policy"),
    @JsonSubTypes.Type(value = SemanticQuery.ReportDownload.class, name = "exams.report_download"),
    @JsonSubTypes.Type(value = SemanticQuery.ReportGenerationPreview.class, name = "exams.report_generation_preview"),
    @JsonSubTypes.Type(value = SemanticQuery.ExamStatistics.class, name = "exams.statistics"),
    @JsonSubTypes.Type(value = SemanticQuery.AssignmentAtomicRead.class, name = "assignments.atomic_read"),
    @JsonSubTypes.Type(value = SemanticQuery.FindAssignment.class, name = "assignments.find"),
    @JsonSubTypes.Type(value = SemanticQuery.AssignmentSubmissionRate.class, name = "assignments.submission_rate"),
    @JsonSubTypes.Type(value = SemanticQuery.AssignmentUnsubmitted.class, name = "assignments.unsubmitted"),
    @JsonSubTypes.Type(value = SemanticQuery.AssignmentRecipientHistory.class, name = "assignments.recipient_history"),
    @JsonSubTypes.Type(value = SemanticQuery.AssignmentRecipientEligibility.class, name = "assignments.recipient_eligibility"),
    @JsonSubTypes.Type(value = SemanticQuery.AssignmentUnsubmittedHistory.class, name = "assignments.unsubmitted_history"),
    @JsonSubTypes.Type(value = SemanticQuery.AssignmentScoreComparison.class, name = "assignments.score_comparison"),
    @JsonSubTypes.Type(value = SemanticQuery.SubmissionStatistics.class, name = "assignments.submission_statistics")
})
public sealed interface SemanticQuery {
    String metric();

    /** These queries use only the active principal and current tenant, without an instructor roster. */
    sealed interface PrincipalScoped extends SemanticQuery
            permits ScheduleInputDraft, AssignmentAtomicRead, CurrentAccountDetails, CurrentTenantIdentity, CurrentTenantBranding, ReviewAcademyScope, TenantRenameGuard, TenantDeletionGuard, SchedulePreview, SchedulePolicy, SummaryScopeRequirements, WeeklyAnalysisRequirements,
                    UnenrolledActiveStudents, WithdrawalsThisMonth, InstructorClasses, StudentClasses, AssignmentRecipientHistory, AssignmentRecipientEligibility, AssignmentUnsubmittedHistory, AssignmentScoreComparison, ClassEnrollmentPreview, ClassRemovalAnnouncementImpact, AnnouncementGroups, AnnouncementTargetNames, ClassAnnouncementsLastWeek, QuestionAuthorCheck, ClassCancellationNoticePreview, ClassInstructor, StaffTerminationPreview, StaffActivation, StaffOnLeave, PurposeExam, ExamRegistrationCheck, ExamPassRateCoverage, ExamAndQnaOverview, RelativeClassGradeProjection, ExamGradeProjection, ExamPassStatus, OmrJobStatus, OmrDuplicatePolicy, OmrIdentityLinkPolicy, ReportDownload, ReportGenerationPreview {}


    /** An in-chat reminder draft holds input only. It cannot be prepared as a preview. */
    record ScheduleInputDraft(Integer dayOfWeek,Integer hour,Integer minute,String text) implements PrincipalScoped {
        public ScheduleInputDraft {
            if ((dayOfWeek!=null && (dayOfWeek<1 || dayOfWeek>7))
                    || (hour==null)!=(minute==null)
                    || (hour!=null && (hour<0 || hour>23 || minute<0 || minute>59))) {
                throw new IllegalArgumentException("Invalid partial weekly calendar");
            }
            if (text!=null) text=new WeeklyAssistantReminder(1,0,0,text).text();
        }

        public SemanticPendingField missingField() {
            if (dayOfWeek==null) return SemanticPendingField.SCHEDULE_DAY;
            if (hour==null) return SemanticPendingField.SCHEDULE_TIME;
            if (text==null) return SemanticPendingField.SCHEDULE_TEXT;
            return null;
        }

        @Override public String metric() { return "ai.schedule_inputs"; }
    }

    record SchedulePreview(Integer dayOfWeek, Integer hour, Integer minute, String text) implements PrincipalScoped {
        public SchedulePreview {
            if (dayOfWeek != null || hour != null || minute != null || text != null) {
                if (dayOfWeek == null || hour == null || minute == null) {
                    throw new IllegalArgumentException("Incomplete weekly reminder time");
                }
                text = new WeeklyAssistantReminder(dayOfWeek, hour, minute, text).text();
            }
        }
        @Override public String metric() { return "ai.schedule_preview"; }
    }

    record WeeklyAnalysisRequirements(int dayOfWeek) implements PrincipalScoped {
        public WeeklyAnalysisRequirements {
            if (dayOfWeek < 1 || dayOfWeek > 7) throw new IllegalArgumentException("Invalid day of week");
        }
        @Override public String metric() { return "ai.weekly_analysis_requirements"; }
    }

    record SummaryScopeRequirements() implements PrincipalScoped {
        @Override public String metric() { return "ai.summary_scope_requirements"; }
    }

    record SchedulePolicy() implements PrincipalScoped {
        @Override public String metric() { return "ai.schedule_policy"; }
    }


    record Target(String name, @JsonProperty(required=true) boolean fromContext) {
        public Target { name = referenceName(name, fromContext); }
    }
    record StudentTarget(String name, @JsonProperty(required=true) boolean fromContext, String className) {
        public StudentTarget {
            name = referenceName(name, fromContext);
            if (className != null) className = requiredName(className);
        }
    }
    record ScorePredicate(String operator, int value) {
        public ScorePredicate {
            if (!"lt".equals(operator) || value < 0 || value > 10000) {
                throw new IllegalArgumentException("Unsupported score predicate");
            }
        }
    }

    enum AccountProjection {
        @JsonProperty("role") ROLE, @JsonProperty("display_name") DISPLAY_NAME
    }
    record CurrentAccountDetails(AccountProjection projection) implements PrincipalScoped {
        @Override public String metric() { return "auth.current_account"; }
    }
    record CurrentTenantIdentity() implements PrincipalScoped {
        @Override public String metric() { return "tenants.current_identity"; }
    }
    enum BrandingProjection {
        @JsonProperty("display_name") DISPLAY_NAME, @JsonProperty("logo") LOGO
    }
    record CurrentTenantBranding(@JsonInclude(JsonInclude.Include.NON_NULL) BrandingProjection projection)
            implements PrincipalScoped {
        public CurrentTenantBranding() { this(null); }
        @Override public String metric() { return "tenants.current_branding"; }
    }
    record TenantDeletionGuard() implements PrincipalScoped {
        @Override public String metric() { return "tenants.deletion_guard"; }
    }
    record TenantRenameGuard() implements PrincipalScoped {
        @Override public String metric() { return "tenants.rename_guard"; }
    }

    record ActiveCount(Boolean activeOnly) implements SemanticQuery {
        public ActiveCount { activeOnly = activePopulation(activeOnly); }
        @Override public String metric() { return "students.active_count"; }
    }
    record StaffTerminationPreview(String staffName) implements PrincipalScoped {
        public StaffTerminationPreview {
            if (staffName != null) staffName = requiredName(staffName);
        }
        @Override public String metric() { return "staff.termination_preview"; }
    }
    record StaffActivation(String staffName) implements PrincipalScoped {
        public StaffActivation {
            if (staffName != null) staffName = requiredName(staffName);
        }
        @Override public String metric() { return "staff.activation"; }
    }
    record StaffOnLeave() implements PrincipalScoped {
        @Override public String metric() { return "staff.on_leave"; }
    }
    record ActiveStaffCount(Boolean activeOnly) implements SemanticQuery {
        public ActiveStaffCount {
            if (Boolean.FALSE.equals(activeOnly)) throw new IllegalArgumentException("Metric requires active staff");
            activeOnly = true;
        }
        @Override public String metric() { return "staff.active_count"; }
    }
    record ActiveList(Boolean activeOnly, Integer page) implements SemanticQuery {
        public ActiveList { activeOnly = activePopulation(activeOnly); page = validatedPage(page); }
        @Override public String metric() { return "students.active_list"; }
    }
    record UnenrolledActiveStudents(Boolean activeOnly) implements PrincipalScoped {
        public UnenrolledActiveStudents { activeOnly = activePopulation(activeOnly); }
        @Override public String metric() { return "students.unenrolled_active"; }
    }
    record WithdrawalsThisMonth() implements PrincipalScoped {
        @Override public String metric() { return "students.withdrawals_this_month"; }
    }
    record InstructorClasses(String instructorName) implements PrincipalScoped {
        public InstructorClasses {
            if (instructorName != null) instructorName = requiredName(instructorName);
        }
        @Override public String metric() { return "classes.by_instructor"; }
    }
    record ClassCancellationNoticePreview(String className) implements PrincipalScoped {
        public ClassCancellationNoticePreview {
            if (className != null) className = requiredName(className);
        }
        @Override public String metric() { return "content.class_cancellation_notice_preview"; }
    }
    record QuestionAuthorCheck(String questionTitle) implements PrincipalScoped {
        public QuestionAuthorCheck {
            if (questionTitle != null) questionTitle = requiredName(questionTitle);
        }
        @Override public String metric() { return "content.question_author_check"; }
    }
    record ClassAnnouncementsLastWeek(String className) implements PrincipalScoped {
        public ClassAnnouncementsLastWeek {
            if (className != null) className = requiredName(className);
        }
        @Override public String metric() { return "content.class_announcements_last_week"; }
    }
    record AnnouncementTargetNames(String announcementName) implements PrincipalScoped {
        public AnnouncementTargetNames {
            if (announcementName != null) announcementName = requiredName(announcementName);
        }
        @Override public String metric() { return "content.announcement_target_names"; }
    }
    record AnnouncementGroups(String className) implements PrincipalScoped {
        public AnnouncementGroups {
            if (className != null) className = requiredName(className);
        }
        @Override public String metric() { return "content.announcement_groups"; }
    }
    record ClassRemovalAnnouncementImpact(String className) implements PrincipalScoped {
        public ClassRemovalAnnouncementImpact {
            if (className != null) className = requiredName(className);
        }
        @Override public String metric() { return "content.class_removal_announcement_impact"; }
    }
    record ClassEnrollmentPreview(String studentName, String className) implements PrincipalScoped {
        public ClassEnrollmentPreview {
            if (studentName != null) studentName = requiredName(studentName);
            if (className != null) className = requiredName(className);
        }
        @Override public String metric() { return "classes.enrollment_preview"; }
    }
    record StudentClasses(String studentName) implements PrincipalScoped {
        public StudentClasses {
            if (studentName != null) studentName = requiredName(studentName);
        }
        @Override public String metric() { return "classes.by_student"; }
    }
    record ClassInstructor(String className) implements PrincipalScoped {
        public ClassInstructor {
            if (className != null) className = requiredName(className);
        }
        @Override public String metric() { return "classes.current_instructor"; }
    }
    record ClassMembers(Target classTarget, Integer page,
                        @JsonInclude(JsonInclude.Include.NON_DEFAULT) Boolean countOnly) implements SemanticQuery {
        public ClassMembers {
            page = validatedPage(page);
            countOnly = Boolean.TRUE.equals(countOnly);
            if (countOnly && page != 0) throw new IllegalArgumentException("Class count cannot be paginated");
        }

        public ClassMembers(Target classTarget, Integer page) {
            this(classTarget, page, false);
        }
        @Override public String metric() { return "classes.members"; }
    }
    record DistinctStudents(List<Target> classes) implements SemanticQuery {
        public DistinctStudents { classes = immutableTargets(classes); }
        @Override public String metric() { return "classes.distinct_student_count"; }
    }
    record FindStudent(StudentTarget student) implements SemanticQuery {
        @Override public String metric() { return "students.find"; }
    }
    record StudentScores(StudentTarget student, Target exam, Integer page) implements SemanticQuery {
        public StudentScores { page = validatedPage(page); }
        @Override public String metric() { return "students.exam_scores"; }
    }
    record FindExam(Target exam) implements SemanticQuery {
        @Override public String metric() { return "exams.find"; }
    }
    enum ExamPurpose { EXAM_MANAGEMENT, ASSIGNMENT }
    enum GradingType { ABSOLUTE, RELATIVE }

    record RelativeClassGradeProjection(String examName, String className, int scale) implements PrincipalScoped {
        public RelativeClassGradeProjection {
            if (examName != null) examName = requiredName(examName);
            if (className != null) className = requiredName(className);
            if (scale != 5 && scale != 9) throw new IllegalArgumentException("Invalid relative grading scale");
        }
        @Override public String metric() { return "exams.class_grade_projection"; }
    }
    record ExamAndQnaOverview(String examName) implements PrincipalScoped {
        public ExamAndQnaOverview {
            if (examName != null) examName = requiredName(examName);
        }
        @Override public String metric() { return "ai.exam_qna_overview"; }
    }
    record ExamPassRateCoverage(String examName) implements PrincipalScoped {
        public ExamPassRateCoverage {
            if (examName != null) examName = requiredName(examName);
        }
        @Override public String metric() { return "exams.pass_rate_coverage"; }
    }
    record ExamRegistrationCheck(String examName) implements PrincipalScoped {
        public ExamRegistrationCheck {
            if (examName != null) examName = requiredName(examName);
        }
        @Override public String metric() { return "exams.registration_check"; }
    }
    record PurposeExam(Target exam, ExamPurpose purpose) implements PrincipalScoped {
        public PurposeExam {
            if (purpose == null) throw new IllegalArgumentException("Exam purpose is required");
        }
        @Override public String metric() { return "exams.find_by_purpose"; }
    }
    record ExamGradeProjection(Target exam, GradingType gradingType, Integer scale, Integer score,
                               Integer maxScore) implements PrincipalScoped {
        public ExamGradeProjection {
            if (scale != null && scale != 5 && scale != 9) {
                throw new IllegalArgumentException("Grade scale must be five or nine");
            }
            if ((score != null && (score < 0 || score > 10000))
                    || (maxScore != null && (maxScore <= 0 || maxScore > 10000))) {
                throw new IllegalArgumentException("Score is outside the supported bound");
            }
        }
        @Override public String metric() { return "exams.grade_projection"; }
    }
    record ExamPassStatus(Target exam, Integer score) implements PrincipalScoped {
        public ExamPassStatus {
            if (score != null && (score < 0 || score > 10000)) {
                throw new IllegalArgumentException("Score is outside the supported bound");
            }
        }
        @Override public String metric() { return "exams.pass_status"; }
    }
    record OmrJobStatus(Target gradingJob) implements PrincipalScoped {
        @Override public String metric() { return "exams.omr_job_status"; }
    }
    record OmrIdentityLinkPolicy() implements PrincipalScoped {
        @Override public String metric() { return "exams.omr_identity_link_policy"; }
    }

    record OmrDuplicatePolicy() implements PrincipalScoped {
        @Override public String metric() { return "exams.omr_duplicate_policy"; }
    }
    record ReportGenerationPreview(String examName) implements PrincipalScoped {
        public ReportGenerationPreview {
            if (examName != null) examName = requiredName(examName);
        }
        @Override public String metric() { return "exams.report_generation_preview"; }
    }
    record ReportDownload(Target reportJob) implements PrincipalScoped {
        @Override public String metric() { return "exams.report_download"; }
    }
    record ExamStatistics(Target exam, List<Target> classScope, ScorePredicate scorePredicate) implements SemanticQuery {
        public ExamStatistics { classScope = immutableTargets(classScope); }
        @Override public String metric() { return "exams.statistics"; }
    }
    enum AssignmentAtomicOperation {
        @JsonProperty("recipient_count") RECIPIENT_COUNT,
        @JsonProperty("current_submissions") CURRENT_SUBMISSIONS,
        @JsonProperty("historical_unsubmitted") HISTORICAL_UNSUBMITTED,
        @JsonProperty("submission_score") SUBMISSION_SCORE
    }
    /** Explicit unresolved references. Existence and visibility are owned by the Assignment port. */
    record AssignmentAtomicRead(AssignmentAtomicOperation operation,String assignmentRef,String studentRef,
                                java.time.Instant asOf) implements PrincipalScoped {
        public AssignmentAtomicRead {
            java.util.Objects.requireNonNull(operation);
            if (assignmentRef!=null) parseReference(assignmentRef);
            if (studentRef!=null) parseReference(studentRef);
            if ((studentRef!=null && operation!=AssignmentAtomicOperation.SUBMISSION_SCORE)
                    || (asOf!=null && operation!=AssignmentAtomicOperation.HISTORICAL_UNSUBMITTED)) {
                throw new IllegalArgumentException("Assignment input does not belong to the requested operation");
            }
        }
        private static long parseReference(String value) {
            if (!value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Invalid numeric reference");
            return Long.parseLong(value);
        }
        public long assignmentId() { return parseReference(assignmentRef); }
        public long studentId() { return parseReference(studentRef); }
        public SemanticPendingField missingField() {
            if (assignmentRef==null) return SemanticPendingField.ASSIGNMENT_REF;
            if (operation==AssignmentAtomicOperation.HISTORICAL_UNSUBMITTED && asOf==null) {
                return SemanticPendingField.ASSIGNMENT_AS_OF;
            }
            if (operation==AssignmentAtomicOperation.SUBMISSION_SCORE && studentRef==null) {
                return SemanticPendingField.ASSIGNMENT_STUDENT_REF;
            }
            return null;
        }
        @Override public String metric() { return "assignments.atomic_read"; }
    }
    record AssignmentScoreComparison(String assignmentName, String studentName) implements PrincipalScoped {
        public AssignmentScoreComparison {
            if (assignmentName != null) assignmentName = requiredName(assignmentName);
            if (studentName != null) studentName = requiredName(studentName);
        }
        @Override public String metric() { return "assignments.score_comparison"; }
    }
    record AssignmentUnsubmittedHistory(String assignmentName, java.time.Instant asOf) implements PrincipalScoped {
        public AssignmentUnsubmittedHistory {
            if (assignmentName != null) assignmentName = requiredName(assignmentName);
        }
        @Override public String metric() { return "assignments.unsubmitted_history"; }
    }
    record AssignmentRecipientEligibility(String assignmentName, String studentName, String className) implements PrincipalScoped {
        public AssignmentRecipientEligibility {
            if (assignmentName != null) assignmentName = requiredName(assignmentName);
            if (studentName != null) studentName = requiredName(studentName);
            if (className != null) className = requiredName(className);
        }
        @Override public String metric() { return "assignments.recipient_eligibility"; }
    }
    record AssignmentRecipientHistory(String assignmentName, String studentName) implements PrincipalScoped {
        public AssignmentRecipientHistory {
            if (assignmentName != null) assignmentName = requiredName(assignmentName);
            if (studentName != null) studentName = requiredName(studentName);
        }
        @Override public String metric() { return "assignments.recipient_history"; }
    }
    record AssignmentUnsubmitted(String assignmentName) implements SemanticQuery {
        public AssignmentUnsubmitted {
            if (assignmentName != null) assignmentName = requiredName(assignmentName);
        }
        @Override public String metric() { return "assignments.unsubmitted"; }
    }
    record AssignmentSubmissionRate(String assignmentName) implements SemanticQuery {
        public AssignmentSubmissionRate {
            if (assignmentName != null) assignmentName = requiredName(assignmentName);
        }
        @Override public String metric() { return "assignments.submission_rate"; }
    }
    record FindAssignment(Target assignment) implements SemanticQuery {
        @Override public String metric() { return "assignments.find"; }
    }
    record SubmissionStatistics(Target assignment, Boolean includeUnsubmitted) implements SemanticQuery {
        @Override public String metric() { return "assignments.submission_statistics"; }
    }

    record AnnouncementAudience(Target announcement) implements SemanticQuery {
        @Override public String metric() { return "content.announcement_audience"; }
    }

    record AnnouncementReaderCount(Target announcement) implements SemanticQuery {
        @Override public String metric() { return "content.announcement_reader_count"; }
    }

    record QnaUnanswered(Integer minAgeHours, Boolean countOnly) implements SemanticQuery {
        public QnaUnanswered {
            if (minAgeHours != null && (minAgeHours < 1 || minAgeHours > 8760)) {
                throw new IllegalArgumentException("Invalid unanswered age");
            }
            countOnly = Boolean.TRUE.equals(countOnly);
        }
        @Override public String metric() { return "content.qna_unanswered"; }
    }

    record QnaAnswerStatus(Target question) implements SemanticQuery {
        @Override public String metric() { return "content.qna_answer_status"; }
    }

    record QnaSummary(Target question) implements SemanticQuery {
        @Override public String metric() { return "content.qna_summary"; }
    }

    record QnaCategory(String label) implements SemanticQuery {
        public QnaCategory {
            if (label != null) label = requiredText(label, 50);
        }
        @Override public String metric() { return "content.qna_category"; }
    }

    record RecentReviews() implements SemanticQuery {
        @Override public String metric() { return "content.reviews_recent"; }
    }

    record ReviewAcademyScope() implements PrincipalScoped {
        @Override public String metric() { return "content.review_academy_scope"; }
    }

    record ReviewPopup() implements SemanticQuery {
        @Override public String metric() { return "content.review_popup"; }
    }

    record ReviewAverageRating() implements SemanticQuery {
        @Override public String metric() { return "content.review_average_rating"; }
    }

    record ReviewDeleteGuard() implements SemanticQuery {
        @Override public String metric() { return "content.review_delete_guard"; }
    }

    record AnnouncementDraft(String title, String body) implements SemanticQuery {
        public AnnouncementDraft {
            if (title != null || body != null) {
                title = requiredText(title, 200);
                body = requiredText(body, 2000);
            }
        }
        @Override public String metric() { return "content.announcement_draft"; }
    }

    private static String requiredText(String text, int maximum) {
        if (text == null || text.isBlank() || text.length() > maximum) {
            throw new IllegalArgumentException("Invalid content text");
        }
        return text;
    }

    private static String referenceName(String name, boolean fromContext) {
        if ((name != null) == fromContext) throw new IllegalArgumentException("Use a name or context reference");
        return name == null ? null : requiredName(name);
    }

    private static String requiredName(String name) {
        String normalized = name.strip();
        if (normalized.isEmpty() || normalized.length() > 200) throw new IllegalArgumentException("Invalid resource name");
        return normalized;
    }

    private static boolean activePopulation(Boolean value) {
        if (Boolean.FALSE.equals(value)) throw new IllegalArgumentException("Metric requires active students");
        return true;
    }

    private static int validatedPage(Integer value) {
        if (value != null && (value < 0 || value > 3)) throw new IllegalArgumentException("Page outside bounded continuation");
        return value == null ? 0 : value;
    }

    private static List<Target> immutableTargets(List<Target> value) {
        if (value == null) return List.of();
        if (value.size() > 10) throw new IllegalArgumentException("Too many class references");
        return List.copyOf(value);
    }
}
