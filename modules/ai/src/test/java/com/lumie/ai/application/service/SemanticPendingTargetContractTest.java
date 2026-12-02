package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.Target;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.AuthorizationStamp;
import com.lumie.ai.application.dto.response.SemanticConversationState.Binding;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.ai.application.dto.response.SemanticConversationState.PendingSlot;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticConversationState.Resource;
import com.lumie.ai.application.dto.response.SemanticConversationState.Slot;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SemanticPendingTargetContractTest {
    private static final Target EXAM = new Target("기말고사", false);
    private static final Target ASSIGNMENT = new Target("독해 과제", false);
    private static final Target CLASS = new Target("A반", false);
    private static final Target ANNOUNCEMENT = new Target("겨울 특강", false);
    private static final Target QUESTION = new Target("보충 수업 일정", false);
    private static final Target JOB = new Target("19", false);
    private static final SemanticQuery.StudentTarget STUDENT =
            new SemanticQuery.StudentTarget("가상 학생", false, "B반");

    record Example(Slot slot, SemanticQuery pending, SemanticQuery resumed) {
        @Override public String toString() {
            return pending.metric() + " requests " + slot;
        }
    }

    static Stream<Example> pendingTargets() {
        return Stream.of(
                new Example(Slot.STUDENT, new SemanticQuery.FindStudent(null), new SemanticQuery.FindStudent(STUDENT)),
                new Example(Slot.STUDENT, new SemanticQuery.StudentScores(null, EXAM, 2),
                        new SemanticQuery.StudentScores(STUDENT, EXAM, 2)),
                new Example(Slot.ASSIGNMENT, new SemanticQuery.FindAssignment(null), new SemanticQuery.FindAssignment(ASSIGNMENT)),
                new Example(Slot.ASSIGNMENT, new SemanticQuery.SubmissionStatistics(null, true),
                        new SemanticQuery.SubmissionStatistics(ASSIGNMENT, true)),
                new Example(Slot.EXAM, new SemanticQuery.FindExam(null), new SemanticQuery.FindExam(EXAM)),
                new Example(Slot.EXAM, new SemanticQuery.PurposeExam(null, SemanticQuery.ExamPurpose.ASSIGNMENT),
                        new SemanticQuery.PurposeExam(EXAM, SemanticQuery.ExamPurpose.ASSIGNMENT)),
                new Example(Slot.EXAM, new SemanticQuery.ExamGradeProjection(null, SemanticQuery.GradingType.RELATIVE, 9, 81, null),
                        new SemanticQuery.ExamGradeProjection(EXAM, SemanticQuery.GradingType.RELATIVE, 9, 81, null)),
                new Example(Slot.EXAM, new SemanticQuery.ExamPassStatus(null, 76), new SemanticQuery.ExamPassStatus(EXAM, 76)),
                new Example(Slot.GRADING_JOB, new SemanticQuery.OmrJobStatus(null), new SemanticQuery.OmrJobStatus(JOB)),
                new Example(Slot.REPORT_JOB, new SemanticQuery.ReportDownload(null), new SemanticQuery.ReportDownload(JOB)),
                new Example(Slot.CLASS, new SemanticQuery.ClassMembers(null, 0, true),
                        new SemanticQuery.ClassMembers(CLASS, 0, true)),
                new Example(Slot.ANNOUNCEMENT, new SemanticQuery.AnnouncementAudience(null),
                        new SemanticQuery.AnnouncementAudience(ANNOUNCEMENT)),
                new Example(Slot.ANNOUNCEMENT, new SemanticQuery.AnnouncementReaderCount(null),
                        new SemanticQuery.AnnouncementReaderCount(ANNOUNCEMENT)),
                new Example(Slot.QNA, new SemanticQuery.QnaAnswerStatus(null), new SemanticQuery.QnaAnswerStatus(QUESTION)),
                new Example(Slot.QNA, new SemanticQuery.QnaSummary(null), new SemanticQuery.QnaSummary(QUESTION)));
    }

    @ParameterizedTest
    @MethodSource("pendingTargets")
    void fillsOnlyThePendingTargetInTheSameTaskAndScope(Example example) {
        var begun = SemanticContextTransitions.begin(SemanticConversationState.empty(2),
                List.of(example.pending()), Scope.CURRENT);
        var slot = new PendingSlot(0, example.slot(), 0);
        var pending = SemanticContextTransitions.waitForTarget(begun, slot);
        var incomplete = SemanticContextTransitions.resume(pending, List.of(example.pending()), Scope.UNSPECIFIED);
        assertThat(incomplete.phase()).isEqualTo(Phase.WAITING_FOR_TARGET);
        assertThat(incomplete.pendingSlots()).containsExactly(slot);
        assertThatThrownBy(() -> SemanticContextTransitions.resume(pending, List.of(example.resumed()), Scope.OTHER))
                .isInstanceOf(IllegalArgumentException.class);

        var resumed = SemanticContextTransitions.resume(pending, List.of(example.resumed()), Scope.UNSPECIFIED);
        assertThat(resumed.taskId()).isEqualTo(pending.taskId());
        assertThat(resumed.contextVersion()).isGreaterThan(pending.contextVersion());
        assertThat(resumed.phase()).isEqualTo(Phase.RESOLVING);
        assertThat(resumed.pendingSlots()).isEmpty();
        assertThat(resumed.activeTask()).containsExactly(example.resumed());
        assertThat(resumed.scopeMention()).isEqualTo(Scope.CURRENT);
    }

    static Stream<SemanticQuery> independentQueries() {
        var name = STUDENT.name();
        var className = CLASS.name();
        return Stream.of(
                new SemanticQuery.CurrentTenantIdentity(),
                new SemanticQuery.CurrentTenantBranding(SemanticQuery.BrandingProjection.LOGO),
                new SemanticQuery.CurrentAccountDetails(SemanticQuery.AccountProjection.ROLE),
                new SemanticQuery.TenantRenameGuard(),
                new SemanticQuery.TenantDeletionGuard(),
                new SemanticQuery.SchedulePreview(2, 9, 30, "보충 수업 알림"),
                new SemanticQuery.WeeklyAnalysisRequirements(2),
                new SemanticQuery.SchedulePolicy(),
                new SemanticQuery.SummaryScopeRequirements(),
                new SemanticQuery.StaffOnLeave(),
                new SemanticQuery.StaffActivation("가상 강사"),
                new SemanticQuery.StaffTerminationPreview("가상 강사"),
                new SemanticQuery.ActiveStaffCount(true),
                new SemanticQuery.ActiveList(true, 0),
                new SemanticQuery.UnenrolledActiveStudents(true),
                new SemanticQuery.WithdrawalsThisMonth(),
                new SemanticQuery.InstructorClasses("가상 강사"),
                new SemanticQuery.StudentClasses(name),
                new SemanticQuery.ClassInstructor(className),
                new SemanticQuery.ClassEnrollmentPreview(name, className),
                new SemanticQuery.ClassCancellationNoticePreview(className),
                new SemanticQuery.ClassRemovalAnnouncementImpact(className),
                new SemanticQuery.AnnouncementGroups(className),
                new SemanticQuery.AnnouncementTargetNames(ANNOUNCEMENT.name()),
                new SemanticQuery.ClassAnnouncementsLastWeek(className),
                new SemanticQuery.QuestionAuthorCheck(QUESTION.name()),
                new SemanticQuery.QnaUnanswered(24, true),
                new SemanticQuery.QnaCategory("보충"),
                new SemanticQuery.RecentReviews(),
                new SemanticQuery.ReviewPopup(),
                new SemanticQuery.ReviewAcademyScope(),
                new SemanticQuery.ReviewAverageRating(),
                new SemanticQuery.ReviewDeleteGuard(),
                new SemanticQuery.AnnouncementDraft("휴강 안내", "휴강 일정을 알립니다."),
                new SemanticQuery.ExamRegistrationCheck(EXAM.name()),
                new SemanticQuery.ExamPassRateCoverage(EXAM.name()),
                new SemanticQuery.ExamAndQnaOverview(EXAM.name()),
                new SemanticQuery.RelativeClassGradeProjection(EXAM.name(), className, 5),
                new SemanticQuery.ReportGenerationPreview(EXAM.name()),
                new SemanticQuery.OmrIdentityLinkPolicy(),
                new SemanticQuery.OmrDuplicatePolicy(),
                new SemanticQuery.AssignmentSubmissionRate(ASSIGNMENT.name()),
                new SemanticQuery.AssignmentUnsubmitted(ASSIGNMENT.name()),
                new SemanticQuery.AssignmentRecipientHistory(ASSIGNMENT.name(), name),
                new SemanticQuery.AssignmentRecipientEligibility(ASSIGNMENT.name(), name, className),
                new SemanticQuery.AssignmentUnsubmittedHistory(ASSIGNMENT.name(), Instant.EPOCH),
                new SemanticQuery.AssignmentScoreComparison(ASSIGNMENT.name(), name),
                new SemanticQuery.AssignmentAtomicRead(SemanticQuery.AssignmentAtomicOperation.SUBMISSION_SCORE, "11", "21", null));
    }

    @ParameterizedTest
    @MethodSource("independentQueries")
    void anIndependentQueryCannotConsumeAPendingStudentChoiceOrBorrowItsBinding(SemanticQuery independent) {
        var studentSlot = new PendingSlot(0, Slot.STUDENT, 0);
        var pendingQuery = new SemanticQuery.FindStudent(null);
        var current = SemanticContextTransitions.begin(SemanticConversationState.empty(0), List.of(pendingQuery), Scope.CURRENT);
        var pending = SemanticContextTransitions.waitForTarget(current, studentSlot);
        assertThatThrownBy(() -> SemanticContextTransitions.resume(pending, List.of(independent), Scope.CURRENT))
                .isInstanceOf(IllegalArgumentException.class);

        var separate = SemanticContextTransitions.begin(pending, List.of(independent), Scope.CURRENT);
        assertThat(separate.taskId()).isNotEqualTo(pending.taskId());
        assertThat(separate.pendingSlots()).isEmpty();
        var unrelated = new Binding(studentSlot, new Resource(Kind.STUDENT, 21L, STUDENT.name(), List.of()));
        var forged = new ResolvedPlan(UUID.randomUUID(), 0, independent, List.of(unrelated), "reader_population",
                new AuthorizationStamp(7L, 41L, "OWNER", List.of()));
        assertThatThrownBy(() -> SemanticContextTransitions.resolved(separate, List.of(forged)))
                .isInstanceOf(IllegalArgumentException.class);
        var boundByReader = new ResolvedPlan(UUID.randomUUID(), 0, independent, List.of(), "reader_population",
                new AuthorizationStamp(7L, 41L, "OWNER", List.of()));
        var prepared = SemanticContextTransitions.resolved(separate, List.of(boundByReader));
        assertThat(prepared.phase()).isEqualTo(Phase.READY);
        assertThat(prepared.selectedRefs()).isEmpty();
    }
}
