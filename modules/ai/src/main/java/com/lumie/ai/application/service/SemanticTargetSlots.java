package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.PendingSlot;
import com.lumie.ai.application.dto.response.SemanticConversationState.Slot;
import java.util.ArrayList;
import java.util.List;

/** Defines the typed target slots a query carries and how to read or replace them. */
final class SemanticTargetSlots {

    private SemanticTargetSlots() {
    }

    static SemanticQuery.Target targetAt(SemanticQuery query,PendingSlot slot) {
        return switch(query) {
            case SemanticQuery.FindStudent student -> slot.slot()==Slot.STUDENT && student.student()!=null
                    ?new SemanticQuery.Target(student.student().name(),student.student().fromContext()):null;
            case SemanticQuery.StudentScores scores -> slot.slot()==Slot.EXAM?scores.exam()
                    :slot.slot()==Slot.STUDENT && scores.student()!=null?new SemanticQuery.Target(scores.student().name(),scores.student().fromContext()):null;
            case SemanticQuery.FindExam exam -> slot.slot()==Slot.EXAM?exam.exam():null;
            case SemanticQuery.PurposeExam queryPurpose -> slot.slot()==Slot.EXAM?queryPurpose.exam():null;
            case SemanticQuery.ExamGradeProjection queryGrade -> slot.slot()==Slot.EXAM?queryGrade.exam():null;
            case SemanticQuery.ExamPassStatus queryPass -> slot.slot()==Slot.EXAM?queryPass.exam():null;
            case SemanticQuery.OmrJobStatus job -> slot.slot()==Slot.GRADING_JOB?job.gradingJob():null;
            case SemanticQuery.OmrDuplicatePolicy ignored -> null;
            case SemanticQuery.OmrIdentityLinkPolicy ignored -> null;
            case SemanticQuery.ReportGenerationPreview ignored -> null;
            case SemanticQuery.ReportDownload job -> slot.slot()==Slot.REPORT_JOB?job.reportJob():null;
            case SemanticQuery.ExamStatistics exam -> slot.slot()==Slot.EXAM?exam.exam()
                    :slot.slot()==Slot.CLASS_SCOPE && slot.ordinal()<exam.classScope().size()?exam.classScope().get(slot.ordinal()):null;
            case SemanticQuery.FindAssignment assignment -> slot.slot()==Slot.ASSIGNMENT?assignment.assignment():null;
            case SemanticQuery.SubmissionStatistics assignment -> slot.slot()==Slot.ASSIGNMENT?assignment.assignment():null;
            case SemanticQuery.ClassMembers members -> slot.slot()==Slot.CLASS?members.classTarget():null;
            case SemanticQuery.DistinctStudents union -> slot.slot()==Slot.CLASSES && slot.ordinal()<union.classes().size()?union.classes().get(slot.ordinal()):null;
            case SemanticQuery.AnnouncementAudience queryAudience -> slot.slot()==Slot.ANNOUNCEMENT?queryAudience.announcement():null;
            case SemanticQuery.AnnouncementReaderCount queryReaders -> slot.slot()==Slot.ANNOUNCEMENT?queryReaders.announcement():null;
            case SemanticQuery.QnaAnswerStatus status -> slot.slot()==Slot.QNA?status.question():null;
            case SemanticQuery.QnaSummary summary -> slot.slot()==Slot.QNA?summary.question():null;
            case SemanticQuery.QnaUnanswered ignored -> null;
            case SemanticQuery.QnaCategory ignored -> null;
            case SemanticQuery.RecentReviews ignored -> null;
            case SemanticQuery.ReviewPopup ignored -> null;
            case SemanticQuery.ReviewAcademyScope ignored -> null;
            case SemanticQuery.ReviewAverageRating ignored -> null;
            case SemanticQuery.ReviewDeleteGuard ignored -> null;
            case SemanticQuery.AnnouncementDraft ignored -> null;
            case SemanticQuery.ActiveCount ignored -> null;
            case SemanticQuery.AssignmentAtomicRead ignored -> null;
            case SemanticQuery.CurrentAccountDetails ignored -> null;
            case SemanticQuery.CurrentTenantIdentity ignored -> null;
            case SemanticQuery.SchedulePolicy ignored -> null;
            case SemanticQuery.SummaryScopeRequirements ignored -> null;
            case SemanticQuery.WeeklyAnalysisRequirements ignored -> null;
            case SemanticQuery.ScheduleInputDraft ignored -> null;
            case SemanticQuery.SchedulePreview ignored -> null;
            case SemanticQuery.CurrentTenantBranding ignored -> null;
            case SemanticQuery.TenantRenameGuard ignored -> null;
            case SemanticQuery.TenantDeletionGuard ignored -> null;
            case SemanticQuery.ActiveStaffCount ignored -> null;
            case SemanticQuery.StaffOnLeave ignored -> null;
            case SemanticQuery.StaffActivation ignored -> null;
            case SemanticQuery.StaffTerminationPreview ignored -> null;
            case SemanticQuery.ActiveList ignored -> null;
            case SemanticQuery.UnenrolledActiveStudents ignored -> null;
            case SemanticQuery.WithdrawalsThisMonth ignored -> null;
            case SemanticQuery.InstructorClasses ignored -> null;
            case SemanticQuery.StudentClasses ignored -> null;
            case SemanticQuery.ClassEnrollmentPreview ignored -> null;
            case SemanticQuery.ClassRemovalAnnouncementImpact ignored -> null;
            case SemanticQuery.AnnouncementGroups ignored -> null;
            case SemanticQuery.AnnouncementTargetNames ignored -> null;
            case SemanticQuery.ClassAnnouncementsLastWeek ignored -> null;
            case SemanticQuery.QuestionAuthorCheck ignored -> null;
            case SemanticQuery.ClassCancellationNoticePreview ignored -> null;
            case SemanticQuery.ExamRegistrationCheck ignored -> null;
            case SemanticQuery.ExamPassRateCoverage ignored -> null;
            case SemanticQuery.ExamAndQnaOverview ignored -> null;
            case SemanticQuery.AssignmentSubmissionRate ignored -> null;
            case SemanticQuery.AssignmentUnsubmitted ignored -> null;
            case SemanticQuery.AssignmentRecipientHistory ignored -> null;
            case SemanticQuery.AssignmentRecipientEligibility ignored -> null;
            case SemanticQuery.AssignmentUnsubmittedHistory ignored -> null;
            case SemanticQuery.AssignmentScoreComparison ignored -> null;
            case SemanticQuery.RelativeClassGradeProjection ignored -> null;
            case SemanticQuery.ClassInstructor ignored -> null;
        };
    }

    static boolean allowsAdditionalSlot(SemanticQuery query, PendingSlot slot) {
        return switch (query) {
            case SemanticQuery.StudentScores ignored -> slot.slot() == Slot.EXAM && slot.ordinal() == 0;
            case SemanticQuery.ExamStatistics exam -> slot.slot() == Slot.CLASS_SCOPE
                    && slot.ordinal() == exam.classScope().size();
            case SemanticQuery.DistinctStudents group -> slot.slot() == Slot.CLASSES
                    && slot.ordinal() == group.classes().size();
            default -> false;
        };
    }

    static List<PendingSlot> requiredSlots(int index,SemanticQuery query) {
        var slots = new ArrayList<PendingSlot>();
        switch (query) {
            case SemanticQuery.FindStudent ignored -> slots.add(new PendingSlot(index,Slot.STUDENT,0));
            case SemanticQuery.StudentScores scores -> {
                slots.add(new PendingSlot(index,Slot.STUDENT,0));
                if (scores.exam()!=null) slots.add(new PendingSlot(index,Slot.EXAM,0));
            }
            case SemanticQuery.FindExam ignored -> slots.add(new PendingSlot(index,Slot.EXAM,0));
            case SemanticQuery.PurposeExam ignored -> slots.add(new PendingSlot(index,Slot.EXAM,0));
            case SemanticQuery.ExamGradeProjection ignored -> slots.add(new PendingSlot(index,Slot.EXAM,0));
            case SemanticQuery.ExamPassStatus ignored -> slots.add(new PendingSlot(index,Slot.EXAM,0));
            case SemanticQuery.OmrJobStatus ignored -> slots.add(new PendingSlot(index,Slot.GRADING_JOB,0));
            case SemanticQuery.OmrDuplicatePolicy ignored -> { }
            case SemanticQuery.OmrIdentityLinkPolicy ignored -> { }
            case SemanticQuery.ReportGenerationPreview ignored -> { }
            case SemanticQuery.ReportDownload ignored -> slots.add(new PendingSlot(index,Slot.REPORT_JOB,0));
            case SemanticQuery.ExamStatistics exam -> {
                slots.add(new PendingSlot(index,Slot.EXAM,0));
                for (int ordinal=0; ordinal<exam.classScope().size(); ordinal++) slots.add(new PendingSlot(index,Slot.CLASS_SCOPE,ordinal));
            }
            case SemanticQuery.FindAssignment ignored -> slots.add(new PendingSlot(index,Slot.ASSIGNMENT,0));
            case SemanticQuery.SubmissionStatistics ignored -> slots.add(new PendingSlot(index,Slot.ASSIGNMENT,0));
            case SemanticQuery.ClassMembers ignored -> slots.add(new PendingSlot(index,Slot.CLASS,0));
            case SemanticQuery.DistinctStudents union -> {
                for (int ordinal=0; ordinal<Math.max(1,union.classes().size()); ordinal++) slots.add(new PendingSlot(index,Slot.CLASSES,ordinal));
            }
            case SemanticQuery.AnnouncementAudience ignored -> slots.add(new PendingSlot(index,Slot.ANNOUNCEMENT,0));
            case SemanticQuery.AnnouncementReaderCount ignored -> slots.add(new PendingSlot(index,Slot.ANNOUNCEMENT,0));
            case SemanticQuery.QnaAnswerStatus ignored -> slots.add(new PendingSlot(index,Slot.QNA,0));
            case SemanticQuery.QnaSummary ignored -> slots.add(new PendingSlot(index,Slot.QNA,0));
            case SemanticQuery.QnaUnanswered ignored -> { }
            case SemanticQuery.QnaCategory ignored -> { }
            case SemanticQuery.RecentReviews ignored -> { }
            case SemanticQuery.ReviewPopup ignored -> { }
            case SemanticQuery.ReviewAcademyScope ignored -> { }
            case SemanticQuery.ReviewAverageRating ignored -> { }
            case SemanticQuery.ReviewDeleteGuard ignored -> { }
            case SemanticQuery.AnnouncementDraft ignored -> { }
            case SemanticQuery.ActiveCount ignored -> { }
            case SemanticQuery.AssignmentAtomicRead ignored -> { }
            case SemanticQuery.CurrentAccountDetails ignored -> { }
            case SemanticQuery.CurrentTenantIdentity ignored -> { }
            case SemanticQuery.SchedulePolicy ignored -> { }
            case SemanticQuery.SummaryScopeRequirements ignored -> { }
            case SemanticQuery.WeeklyAnalysisRequirements ignored -> { }
            case SemanticQuery.ScheduleInputDraft ignored -> { }
            case SemanticQuery.SchedulePreview ignored -> { }
            case SemanticQuery.CurrentTenantBranding ignored -> { }
            case SemanticQuery.TenantRenameGuard ignored -> { }
            case SemanticQuery.TenantDeletionGuard ignored -> { }
            case SemanticQuery.ActiveStaffCount ignored -> { }
            case SemanticQuery.StaffOnLeave ignored -> { }
            case SemanticQuery.StaffActivation ignored -> { }
            case SemanticQuery.StaffTerminationPreview ignored -> { }
            case SemanticQuery.ActiveList ignored -> { }
            case SemanticQuery.UnenrolledActiveStudents ignored -> { }
            case SemanticQuery.WithdrawalsThisMonth ignored -> { }
            case SemanticQuery.InstructorClasses ignored -> { }
            case SemanticQuery.StudentClasses ignored -> { }
            case SemanticQuery.ClassEnrollmentPreview ignored -> { }
            case SemanticQuery.ClassRemovalAnnouncementImpact ignored -> { }
            case SemanticQuery.AnnouncementGroups ignored -> { }
            case SemanticQuery.AnnouncementTargetNames ignored -> { }
            case SemanticQuery.ClassAnnouncementsLastWeek ignored -> { }
            case SemanticQuery.QuestionAuthorCheck ignored -> { }
            case SemanticQuery.ClassCancellationNoticePreview ignored -> { }
            case SemanticQuery.ExamRegistrationCheck ignored -> { }
            case SemanticQuery.ExamPassRateCoverage ignored -> { }
            case SemanticQuery.ExamAndQnaOverview ignored -> { }
            case SemanticQuery.AssignmentSubmissionRate ignored -> { }
            case SemanticQuery.AssignmentUnsubmitted ignored -> { }
            case SemanticQuery.AssignmentRecipientHistory ignored -> { }
            case SemanticQuery.AssignmentRecipientEligibility ignored -> { }
            case SemanticQuery.AssignmentUnsubmittedHistory ignored -> { }
            case SemanticQuery.AssignmentScoreComparison ignored -> { }
            case SemanticQuery.RelativeClassGradeProjection ignored -> { }
            case SemanticQuery.ClassInstructor ignored -> { }
        }
        return List.copyOf(slots);
    }

    static SemanticQuery replaceTarget(SemanticQuery query, PendingSlot slot, SemanticQuery.Target target) {
        return switch (query) {
            case SemanticQuery.ExamStatistics exam -> {
                if (slot.slot()==Slot.EXAM) yield new SemanticQuery.ExamStatistics(target,exam.classScope(),exam.scorePredicate());
                if (slot.slot()==Slot.CLASS_SCOPE) {
                    var scope = replaceListTarget(exam.classScope(),slot.ordinal(),target);
                    yield scope==null ? null : new SemanticQuery.ExamStatistics(exam.exam(),scope,exam.scorePredicate());
                }
                yield null;
            }
            case SemanticQuery.StudentScores scores -> {
                if (slot.slot()==Slot.STUDENT) yield new SemanticQuery.StudentScores(studentTarget(scores.student(),target),scores.exam(),scores.page());
                if (slot.slot()==Slot.EXAM) yield new SemanticQuery.StudentScores(scores.student(),target,scores.page());
                yield null;
            }
            case SemanticQuery.FindStudent student -> slot.slot()==Slot.STUDENT ? new SemanticQuery.FindStudent(studentTarget(student.student(),target)) : null;
            case SemanticQuery.FindExam ignored -> slot.slot()==Slot.EXAM ? new SemanticQuery.FindExam(target) : null;
            case SemanticQuery.PurposeExam queryPurpose -> slot.slot()==Slot.EXAM?new SemanticQuery.PurposeExam(target,queryPurpose.purpose()):null;
            case SemanticQuery.ExamGradeProjection queryGrade -> slot.slot()==Slot.EXAM?new SemanticQuery.ExamGradeProjection(target,queryGrade.gradingType(),queryGrade.scale(),queryGrade.score(),queryGrade.maxScore()):null;
            case SemanticQuery.ExamPassStatus queryPass -> slot.slot()==Slot.EXAM?new SemanticQuery.ExamPassStatus(target,queryPass.score()):null;
            case SemanticQuery.OmrJobStatus job -> slot.slot()==Slot.GRADING_JOB?new SemanticQuery.OmrJobStatus(target):null;
            case SemanticQuery.OmrDuplicatePolicy ignored -> null;
            case SemanticQuery.OmrIdentityLinkPolicy ignored -> null;
            case SemanticQuery.ReportGenerationPreview ignored -> null;
            case SemanticQuery.ReportDownload job -> slot.slot()==Slot.REPORT_JOB?new SemanticQuery.ReportDownload(target):null;
            case SemanticQuery.FindAssignment ignored -> slot.slot()==Slot.ASSIGNMENT ? new SemanticQuery.FindAssignment(target) : null;
            case SemanticQuery.SubmissionStatistics assignment -> slot.slot()==Slot.ASSIGNMENT ? new SemanticQuery.SubmissionStatistics(target,assignment.includeUnsubmitted()) : null;
            case SemanticQuery.ClassMembers members -> slot.slot()==Slot.CLASS ? new SemanticQuery.ClassMembers(target,members.page(),members.countOnly()) : null;
            case SemanticQuery.DistinctStudents union -> {
                var classes = slot.slot()==Slot.CLASSES ? replaceListTarget(union.classes(),slot.ordinal(),target) : null;
                yield classes==null ? null : new SemanticQuery.DistinctStudents(classes);
            }
            case SemanticQuery.AnnouncementAudience ignored -> slot.slot()==Slot.ANNOUNCEMENT?new SemanticQuery.AnnouncementAudience(target):null;
            case SemanticQuery.AnnouncementReaderCount ignored -> slot.slot()==Slot.ANNOUNCEMENT?new SemanticQuery.AnnouncementReaderCount(target):null;
            case SemanticQuery.QnaAnswerStatus ignored -> slot.slot()==Slot.QNA?new SemanticQuery.QnaAnswerStatus(target):null;
            case SemanticQuery.QnaSummary ignored -> slot.slot()==Slot.QNA?new SemanticQuery.QnaSummary(target):null;
            case SemanticQuery.QnaUnanswered ignored -> null;
            case SemanticQuery.QnaCategory ignored -> null;
            case SemanticQuery.RecentReviews ignored -> null;
            case SemanticQuery.ReviewPopup ignored -> null;
            case SemanticQuery.ReviewAcademyScope ignored -> null;
            case SemanticQuery.ReviewAverageRating ignored -> null;
            case SemanticQuery.ReviewDeleteGuard ignored -> null;
            case SemanticQuery.AnnouncementDraft ignored -> null;
            case SemanticQuery.ActiveCount ignored -> null;
            case SemanticQuery.AssignmentAtomicRead ignored -> null;
            case SemanticQuery.CurrentAccountDetails ignored -> null;
            case SemanticQuery.CurrentTenantIdentity ignored -> null;
            case SemanticQuery.SchedulePolicy ignored -> null;
            case SemanticQuery.SummaryScopeRequirements ignored -> null;
            case SemanticQuery.WeeklyAnalysisRequirements ignored -> null;
            case SemanticQuery.ScheduleInputDraft ignored -> null;
            case SemanticQuery.SchedulePreview ignored -> null;
            case SemanticQuery.CurrentTenantBranding ignored -> null;
            case SemanticQuery.TenantRenameGuard ignored -> null;
            case SemanticQuery.TenantDeletionGuard ignored -> null;
            case SemanticQuery.ActiveStaffCount ignored -> null;
            case SemanticQuery.StaffOnLeave ignored -> null;
            case SemanticQuery.StaffActivation ignored -> null;
            case SemanticQuery.StaffTerminationPreview ignored -> null;
            case SemanticQuery.ActiveList ignored -> null;
            case SemanticQuery.UnenrolledActiveStudents ignored -> null;
            case SemanticQuery.WithdrawalsThisMonth ignored -> null;
            case SemanticQuery.InstructorClasses ignored -> null;
            case SemanticQuery.StudentClasses ignored -> null;
            case SemanticQuery.ClassEnrollmentPreview ignored -> null;
            case SemanticQuery.ClassRemovalAnnouncementImpact ignored -> null;
            case SemanticQuery.AnnouncementGroups ignored -> null;
            case SemanticQuery.AnnouncementTargetNames ignored -> null;
            case SemanticQuery.ClassAnnouncementsLastWeek ignored -> null;
            case SemanticQuery.QuestionAuthorCheck ignored -> null;
            case SemanticQuery.ClassCancellationNoticePreview ignored -> null;
            case SemanticQuery.ExamRegistrationCheck ignored -> null;
            case SemanticQuery.ExamPassRateCoverage ignored -> null;
            case SemanticQuery.ExamAndQnaOverview ignored -> null;
            case SemanticQuery.AssignmentSubmissionRate ignored -> null;
            case SemanticQuery.AssignmentUnsubmitted ignored -> null;
            case SemanticQuery.AssignmentRecipientHistory ignored -> null;
            case SemanticQuery.AssignmentRecipientEligibility ignored -> null;
            case SemanticQuery.AssignmentUnsubmittedHistory ignored -> null;
            case SemanticQuery.AssignmentScoreComparison ignored -> null;
            case SemanticQuery.RelativeClassGradeProjection ignored -> null;
            case SemanticQuery.ClassInstructor ignored -> null;
        };
    }

    private static SemanticQuery.StudentTarget studentTarget(SemanticQuery.StudentTarget previous, SemanticQuery.Target target) {
        return new SemanticQuery.StudentTarget(target.name(),target.fromContext(),previous==null ? null : previous.className());
    }

    private static List<SemanticQuery.Target> replaceListTarget(List<SemanticQuery.Target> previous, int ordinal, SemanticQuery.Target target) {
        if (ordinal>previous.size()) return null;
        var updated = new ArrayList<>(previous);
        if (ordinal==updated.size()) updated.add(target); else updated.set(ordinal,target);
        return updated;
    }
}
