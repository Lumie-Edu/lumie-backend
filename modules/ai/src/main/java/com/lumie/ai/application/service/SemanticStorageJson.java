package com.lumie.ai.application.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.cfg.MapperConfig;
import com.fasterxml.jackson.databind.introspect.Annotated;
import com.fasterxml.jackson.databind.introspect.AnnotatedClass;
import com.fasterxml.jackson.databind.introspect.AnnotatedMember;
import com.fasterxml.jackson.databind.introspect.NopAnnotationIntrospector;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.jsontype.NamedType;
import com.fasterxml.jackson.databind.jsontype.TypeResolverBuilder;
import com.fasterxml.jackson.databind.jsontype.impl.StdTypeResolverBuilder;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.lumie.ai.application.dto.request.SemanticPendingField;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import java.util.stream.Collectors;
import java.util.Locale;
import java.util.Set;

/**
 * Database JSON for semantic state v2, evidence v2 and selection receipts v1.
 * Canonical records carry the application values. Their HTTP Jackson annotations and
 * the application's HTTP ObjectMapper do not define the format persisted here.
 */
final class SemanticStorageJson {

    private static final List<NamedType> QUERIES = List.of(
            new NamedType(SemanticQuery.ScheduleInputDraft.class, "ai.schedule_inputs"),
            new NamedType(SemanticQuery.SchedulePreview.class, "ai.schedule_preview"),
            new NamedType(SemanticQuery.SchedulePolicy.class, "ai.schedule_policy"),
            new NamedType(SemanticQuery.SummaryScopeRequirements.class, "ai.summary_scope_requirements"),
            new NamedType(SemanticQuery.WeeklyAnalysisRequirements.class, "ai.weekly_analysis_requirements"),
            new NamedType(SemanticQuery.CurrentAccountDetails.class, "auth.current_account"),
            new NamedType(SemanticQuery.CurrentTenantIdentity.class, "tenants.current_identity"),
            new NamedType(SemanticQuery.CurrentTenantBranding.class, "tenants.current_branding"),
            new NamedType(SemanticQuery.TenantRenameGuard.class, "tenants.rename_guard"),
            new NamedType(SemanticQuery.TenantDeletionGuard.class, "tenants.deletion_guard"),
            new NamedType(SemanticQuery.AnnouncementAudience.class, "content.announcement_audience"),
            new NamedType(SemanticQuery.AnnouncementReaderCount.class, "content.announcement_reader_count"),
            new NamedType(SemanticQuery.QnaUnanswered.class, "content.qna_unanswered"),
            new NamedType(SemanticQuery.QnaAnswerStatus.class, "content.qna_answer_status"),
            new NamedType(SemanticQuery.QnaSummary.class, "content.qna_summary"),
            new NamedType(SemanticQuery.QuestionAuthorCheck.class, "content.question_author_check"),
            new NamedType(SemanticQuery.QnaCategory.class, "content.qna_category"),
            new NamedType(SemanticQuery.RecentReviews.class, "content.reviews_recent"),
            new NamedType(SemanticQuery.ReviewPopup.class, "content.review_popup"),
            new NamedType(SemanticQuery.ReviewAcademyScope.class, "content.review_academy_scope"),
            new NamedType(SemanticQuery.ReviewAverageRating.class, "content.review_average_rating"),
            new NamedType(SemanticQuery.ReviewDeleteGuard.class, "content.review_delete_guard"),
            new NamedType(SemanticQuery.AnnouncementDraft.class, "content.announcement_draft"),
            new NamedType(SemanticQuery.ActiveCount.class, "students.active_count"),
            new NamedType(SemanticQuery.StaffOnLeave.class, "staff.on_leave"),
            new NamedType(SemanticQuery.StaffTerminationPreview.class, "staff.termination_preview"),
            new NamedType(SemanticQuery.StaffActivation.class, "staff.activation"),
            new NamedType(SemanticQuery.ActiveStaffCount.class, "staff.active_count"),
            new NamedType(SemanticQuery.ActiveList.class, "students.active_list"),
            new NamedType(SemanticQuery.UnenrolledActiveStudents.class, "students.unenrolled_active"),
            new NamedType(SemanticQuery.WithdrawalsThisMonth.class, "students.withdrawals_this_month"),
            new NamedType(SemanticQuery.ClassInstructor.class, "classes.current_instructor"),
            new NamedType(SemanticQuery.InstructorClasses.class, "classes.by_instructor"),
            new NamedType(SemanticQuery.StudentClasses.class, "classes.by_student"),
            new NamedType(SemanticQuery.ClassEnrollmentPreview.class, "classes.enrollment_preview"),
            new NamedType(SemanticQuery.ClassRemovalAnnouncementImpact.class, "content.class_removal_announcement_impact"),
            new NamedType(SemanticQuery.AnnouncementGroups.class, "content.announcement_groups"),
            new NamedType(SemanticQuery.AnnouncementTargetNames.class, "content.announcement_target_names"),
            new NamedType(SemanticQuery.ClassAnnouncementsLastWeek.class, "content.class_announcements_last_week"),
            new NamedType(SemanticQuery.ClassCancellationNoticePreview.class, "content.class_cancellation_notice_preview"),
            new NamedType(SemanticQuery.ClassMembers.class, "classes.members"),
            new NamedType(SemanticQuery.DistinctStudents.class, "classes.distinct_student_count"),
            new NamedType(SemanticQuery.FindStudent.class, "students.find"),
            new NamedType(SemanticQuery.StudentScores.class, "students.exam_scores"),
            new NamedType(SemanticQuery.FindExam.class, "exams.find"),
            new NamedType(SemanticQuery.PurposeExam.class, "exams.find_by_purpose"),
            new NamedType(SemanticQuery.ExamRegistrationCheck.class, "exams.registration_check"),
            new NamedType(SemanticQuery.ExamPassRateCoverage.class, "exams.pass_rate_coverage"),
            new NamedType(SemanticQuery.ExamAndQnaOverview.class, "ai.exam_qna_overview"),
            new NamedType(SemanticQuery.RelativeClassGradeProjection.class, "exams.class_grade_projection"),
            new NamedType(SemanticQuery.ExamGradeProjection.class, "exams.grade_projection"),
            new NamedType(SemanticQuery.ExamPassStatus.class, "exams.pass_status"),
            new NamedType(SemanticQuery.OmrJobStatus.class, "exams.omr_job_status"),
            new NamedType(SemanticQuery.OmrDuplicatePolicy.class, "exams.omr_duplicate_policy"),
            new NamedType(SemanticQuery.OmrIdentityLinkPolicy.class, "exams.omr_identity_link_policy"),
            new NamedType(SemanticQuery.ReportDownload.class, "exams.report_download"),
            new NamedType(SemanticQuery.ReportGenerationPreview.class, "exams.report_generation_preview"),
            new NamedType(SemanticQuery.ExamStatistics.class, "exams.statistics"),
            new NamedType(SemanticQuery.AssignmentAtomicRead.class, "assignments.atomic_read"),
            new NamedType(SemanticQuery.FindAssignment.class, "assignments.find"),
            new NamedType(SemanticQuery.AssignmentSubmissionRate.class, "assignments.submission_rate"),
            new NamedType(SemanticQuery.AssignmentUnsubmitted.class, "assignments.unsubmitted"),
            new NamedType(SemanticQuery.AssignmentRecipientHistory.class, "assignments.recipient_history"),
            new NamedType(SemanticQuery.AssignmentRecipientEligibility.class, "assignments.recipient_eligibility"),
            new NamedType(SemanticQuery.AssignmentUnsubmittedHistory.class, "assignments.unsubmitted_history"),
            new NamedType(SemanticQuery.AssignmentScoreComparison.class, "assignments.score_comparison"),
            new NamedType(SemanticQuery.SubmissionStatistics.class, "assignments.submission_statistics"));
    private static final List<NamedType> VALUES = List.of(
            new NamedType(Count.class, "count"),
            new NamedType(Students.class, "students"),
            new NamedType(StudentWithdrawals.class, "student_withdrawals"),
            new NamedType(StaffOnLeaveNames.class, "staff_on_leave_names"),
            new NamedType(StaffTerminationEvidence.class, "staff_termination_preview"),
            new NamedType(StaffActivationEvidence.class, "staff_activation"),
            new NamedType(ClassInstructorEvidence.class, "class_instructor"),
            new NamedType(InstructorClassList.class, "instructor_class_list"),
            new NamedType(StudentClassList.class, "student_class_list"),
            new NamedType(ClassEnrollmentEvidence.class, "class_enrollment_preview"),
            new NamedType(ClassRemovalAnnouncementEvidence.class, "class_removal_announcement_impact"),
            new NamedType(AnnouncementGroupsEvidence.class, "announcement_groups"),
            new NamedType(AnnouncementTargetNamesEvidence.class, "announcement_target_names"),
            new NamedType(ClassAnnouncementsLastWeekEvidence.class, "class_announcements_last_week"),
            new NamedType(QuestionAuthorEvidence.class, "question_author_check"),
            new NamedType(ClassCancellationNoticeEvidence.class, "class_cancellation_notice_preview"),
            new NamedType(Identified.class, "identified"),
            new NamedType(ExamStats.class, "exam_stats"),
            new NamedType(AssignmentAtomicEvidence.class, "assignment_atomic_read"),
            new NamedType(AssignmentSubmissionRateEvidence.class, "assignment_submission_rate"),
            new NamedType(AssignmentUnsubmittedEvidence.class, "assignment_unsubmitted"),
            new NamedType(AssignmentRecipientHistoryEvidence.class, "assignment_recipient_history"),
            new NamedType(AssignmentRecipientEligibilityEvidence.class, "assignment_recipient_eligibility"),
            new NamedType(AssignmentUnsubmittedHistoryEvidence.class, "assignment_unsubmitted_history"),
            new NamedType(AssignmentScoreComparisonEvidence.class, "assignment_score_comparison"),
            new NamedType(SubmissionStats.class, "submission_stats"),
            new NamedType(StudentScores.class, "student_scores"),
            new NamedType(ContentAudience.class, "content_audience"),
            new NamedType(ContentQnaList.class, "content_qna_list"),
            new NamedType(ContentQnaStatus.class, "content_qna_status"),
            new NamedType(ContentText.class, "content_text"),
            new NamedType(ContentPopup.class, "content_popup"),
            new NamedType(ContentPolicy.class, "content_policy"),
            new NamedType(ExamGradeEvidence.class, "exam_grade_projection"),
            new NamedType(ExamRegistrationEvidence.class, "exam_registration_check"),
            new NamedType(ExamPassRateCoverageEvidence.class, "exam_pass_rate_coverage"),
            new NamedType(ExamQnaOverviewEvidence.class, "exam_qna_overview"),
            new NamedType(ClassGradeEvidence.class, "class_grade_projection"),
            new NamedType(ExamPassEvidence.class, "exam_pass_status"),
            new NamedType(OmrJobEvidence.class, "omr_job_status"),
            new NamedType(ReportGenerationPreviewEvidence.class, "report_generation_preview"),
            new NamedType(ReportDownloadEvidence.class, "report_download"));

    private static final Set<Class<?>> LOWERCASE_ENUMS = Set.of(
            SemanticTurnRequests.Scope.class, SemanticTurnRequests.Mode.class, SemanticTurnRequests.Template.class,
            SemanticTurnRequests.Disposition.class, SemanticTurnRequests.ClarificationField.class,
            SemanticPendingField.class, SemanticQuery.AccountProjection.class, SemanticQuery.BrandingProjection.class,
            SemanticQuery.AssignmentAtomicOperation.class);

    private static final ObjectMapper MAPPER = createMapper();

    private SemanticStorageJson() {}

    static JsonNode encode(Object value) {
        return MAPPER.valueToTree(value);
    }

    static <T> T decode(JsonNode value, Class<T> type) {
        return MAPPER.convertValue(value, type);
    }

    private static ObjectMapper createMapper() {
        requireCompleteTable(SemanticQuery.class, QUERIES);
        requireCompleteTable(Values.class, VALUES);
        var mapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .annotationIntrospector(new StorageAnnotations())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                        DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                        DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        for (var type : List.of(LogicalType.Integer, LogicalType.Float, LogicalType.Boolean)) {
            mapper.coercionConfigFor(type).setCoercion(CoercionInputShape.String, CoercionAction.Fail);
        }
        mapper.coercionConfigFor(LogicalType.Boolean).setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
        return mapper;
    }

    private static void requireCompleteTable(Class<?> root, List<NamedType> table) {
        var registered = table.stream().map(NamedType::getType).collect(Collectors.toSet());
        var declared = leafTypes(root).collect(Collectors.toSet());
        if (registered.size() != table.size() || !registered.equals(declared)
                || table.stream().map(NamedType::getName).distinct().count() != table.size()) {
            throw new IllegalStateException("Invalid database JSON type table for " + root.getSimpleName());
        }
    }

    private static Stream<Class<?>> leafTypes(Class<?> type) {
        return type.isSealed() ? Arrays.stream(type.getPermittedSubclasses()).flatMap(SemanticStorageJson::leafTypes)
                : Stream.of(type);
    }

    private static final class StorageAnnotations extends NopAnnotationIntrospector {
        @Override
        public TypeResolverBuilder<?> findTypeResolver(MapperConfig<?> config, AnnotatedClass annotated, JavaType type) {
            var raw = annotated.getRawType();
            if (SemanticQuery.class.isAssignableFrom(raw)) return namedType("metric");
            if (Values.class.isAssignableFrom(raw)) return namedType("kind");
            return null;
        }

        private static StdTypeResolverBuilder namedType(String property) {
            return new StdTypeResolverBuilder().init(JsonTypeInfo.Id.NAME, null)
                    .inclusion(JsonTypeInfo.As.PROPERTY).typeProperty(property);
        }

        @Override
        public List<NamedType> findSubtypes(Annotated annotated) {
            var raw = annotated.getRawType();
            if (SemanticQuery.class.isAssignableFrom(raw)) return QUERIES;
            if (Values.class.isAssignableFrom(raw)) return VALUES;
            return null;
        }

        @Override
        public String[] findEnumValues(MapperConfig<?> config, AnnotatedClass annotated, Enum<?>[] values, String[] names) {
            if (LOWERCASE_ENUMS.contains(annotated.getRawType())) {
                for (int index = 0; index < values.length; index++) {
                    names[index] = values[index].name().toLowerCase(Locale.ROOT);
                }
            }
            return names;
        }

        @Override
        public JsonInclude.Value findPropertyInclusion(Annotated annotated) {
            if (annotated instanceof AnnotatedClass type && type.getRawType() == Answer.class) {
                return JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.USE_DEFAULTS);
            }
            if (annotated instanceof AnnotatedMember field && field.getDeclaringClass() == SemanticQuery.ClassMembers.class
                    && field.getName().equals("countOnly")) {
                return JsonInclude.Value.construct(JsonInclude.Include.NON_DEFAULT, JsonInclude.Include.USE_DEFAULTS);
            }
            if (annotated instanceof AnnotatedMember field
                    && isOptionalStorageProperty(field.getDeclaringClass(), field.getName())) {
                return JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.USE_DEFAULTS);
            }
            return JsonInclude.Value.empty();
        }

        private static boolean isOptionalStorageProperty(Class<?> owner, String property) {
            if (owner == Document.class) return property.equals("preparedState");
            if (owner == OutputScope.class) return property.endsWith("Approval");
            if (owner == SemanticTurnRequests.Conclude.class) {
                return property.equals("pendingQuery") || property.equals("pendingField");
            }
            if (owner == SemanticQuery.CurrentTenantBranding.class) return property.equals("projection");
            if (owner == SemanticConversationState.class) {
                return property.equals("pendingField");
            }
            return property.equals("target") && (owner == ReportGenerationPreviewEvidence.class
                    || owner == StaffTerminationEvidence.class || owner == ClassEnrollmentEvidence.class
                    || owner == ClassCancellationNoticeEvidence.class);
        }
    }
}
