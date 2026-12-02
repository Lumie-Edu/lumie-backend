package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.response.SemanticExecution.*;

/** The compiler requires a model projection for every new internal evidence type. */
final class SemanticEvidenceProjection {
    private SemanticEvidenceProjection() {}

    static Values forModel(Values evidence) {
        return switch (evidence) {
            case Count value -> value;
            case Students value -> value;
            case StudentWithdrawals value -> value;
            case StaffTerminationEvidence value -> new StaffTerminationEvidence(value.outcome(), value.staffName(), null);
            case StaffActivationEvidence value -> value;
            case StaffOnLeaveNames value -> value;
            case InstructorClassList value -> value;
            case StudentClassList value -> value;
            case ClassEnrollmentEvidence value -> new ClassEnrollmentEvidence(value.outcome(), value.studentName(), value.className(), null);
            case ClassRemovalAnnouncementEvidence value -> value;
            case AnnouncementGroupsEvidence value -> value;
            case AnnouncementTargetNamesEvidence value -> value;
            case ClassAnnouncementsLastWeekEvidence value -> value;
            case QuestionAuthorEvidence value -> value;
            case ClassCancellationNoticeEvidence value -> new ClassCancellationNoticeEvidence(value.outcome(), value.className(), value.cancellationDate(), null);
            case ClassInstructorEvidence value -> value;
            case Identified value -> value;
            case ExamStats value -> value;
            case AssignmentAtomicEvidence value -> value;
            case AssignmentSubmissionRateEvidence value -> value;
            case AssignmentUnsubmittedEvidence value -> value;
            case AssignmentRecipientHistoryEvidence value -> value;
            case AssignmentRecipientEligibilityEvidence value -> value;
            case AssignmentUnsubmittedHistoryEvidence value -> value;
            case AssignmentScoreComparisonEvidence value -> value;
            case SubmissionStats value -> value;
            case StudentScores value -> value;
            case ContentAudience value -> value;
            case ContentQnaList value -> value;
            case ContentQnaStatus value -> value;
            case ContentText value -> value;
            case ContentPopup value -> value;
            case ContentPolicy value -> value;
            case ExamGradeEvidence value -> value;
            case ExamRegistrationEvidence value -> value;
            case ExamPassRateCoverageEvidence value -> value;
            case ExamQnaOverviewEvidence value -> value;
            case ClassGradeEvidence value -> value;
            case ExamPassEvidence value -> value;
            case OmrJobEvidence value -> value;
            case ReportGenerationPreviewEvidence value -> new ReportGenerationPreviewEvidence(value.outcome(), value.examName(), value.studentCount(), null);
            case ReportDownloadEvidence value -> value;
        };
    }
}
