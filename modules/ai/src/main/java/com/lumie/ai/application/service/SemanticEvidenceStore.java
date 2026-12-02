package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.SemanticJson;
import com.lumie.ai.application.dto.response.SemanticExecution.Document;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public final class SemanticEvidenceStore {
    private final ObjectMapper mapper;
    public SemanticEvidenceStore(ObjectMapper mapper) { this.mapper=SemanticJson.strictCopy(mapper); }
    public Optional<Document> load(AcademyAssistantTurn turn) {
        if (turn.getEvidenceJson()==null || turn.getEvidenceJson().isNull()) return Optional.empty();
        if ("output_authorization".equals(turn.getEvidenceJson().path("documentType").asText())) return Optional.empty();
        var document=decode(turn.getEvidenceJson(),Document.class);
        if (document.semanticVersion()!=2) throw new AiException(AiErrorCode.INVALID_TOOL);
        return Optional.of(document);
    }
    public Optional<OutputDocument> loadOutput(AcademyAssistantTurn turn) {
        var json=turn.getEvidenceJson();
        if (json==null || !"output_authorization".equals(json.path("documentType").asText())) return Optional.empty();
        return Optional.of(decode(json,OutputDocument.class));
    }
    private <T> T decode(JsonNode json,Class<T> type) {
        try { return mapper.convertValue(json,type); }
        catch (IllegalArgumentException error) {
            // Persistence diagnostics never include serialized facts or resource labels.
            throw new AiException(AiErrorCode.INVALID_TOOL);
        }
    }
    public void write(AcademyAssistantTurn turn,Document document) { turn.replaceEvidence(mapper.valueToTree(document)); }
    public void compactCompleted(AcademyAssistantTurn turn) {
        try {
            if (loadOutput(turn).isPresent()) {
                turn.completeWithAuthorization(turn.getResponseJson(),turn.getEvidenceJson(),turn.getFinishedAt());
                return;
            }
            var document=load(turn).orElseThrow(() -> new AiException(AiErrorCode.INVALID_TOOL));
            var kind=document.prepareFingerprint()!=null && document.prepareFingerprint().startsWith("no_read:")?CompletionKind.NO_READ:CompletionKind.READ;
            complete(turn,document,kind,turn.getResponseJson(),turn.getFinishedAt());
        } catch (IllegalArgumentException | NullPointerException error) {
            throw new AiException(AiErrorCode.INVALID_TOOL);
        }
    }
    public void complete(AcademyAssistantTurn turn,Document document,CompletionKind kind,JsonNode response,Instant finishedAt) {
        if (document.prepareFingerprint()==null || document.prepareFingerprint().isBlank()
                || document.prepareFingerprint().startsWith("no_read:")!=(kind==CompletionKind.NO_READ)
                || (kind==CompletionKind.NO_READ && (!document.planIds().isEmpty() || !document.evidence().isEmpty() || !document.notices().isEmpty()))) {
            throw new AiException(AiErrorCode.INVALID_TOOL);
        }
        var scopes=document.evidence().stream().map(evidence -> {
            var result=evidence.result();
            return new OutputScope(authorizationQuery(result.query()),result.population(),result.resources().stream()
                    .map(binding -> CanonicalReference.from(binding.resource())).distinct().toList(),result.authorization(),result.asOf(),result.complete(),
                    result.query() instanceof SemanticQuery.FindStudent && result.authorization().role().equals("INSTRUCTOR")
                            && !result.hasVerifiedStudentDisclosure()?1:2,
                    result.complete() && result.values() instanceof StaffTerminationEvidence preview && preview.target()!=null
                            ? new StaffTerminationApproval(java.util.UUID.fromString(evidence.evidenceId()),evidence.planId(),preview.target()) : null,
                    result.complete() && result.values() instanceof ClassEnrollmentEvidence preview && preview.target()!=null
                            ? new ClassEnrollmentApproval(java.util.UUID.fromString(evidence.evidenceId()),evidence.planId(),preview.target()) : null,
                    result.complete() && result.values() instanceof ReportGenerationPreviewEvidence preview && preview.target()!=null
                            ? new ReportPreviewApproval(evidence.planId(), preview.target()) : null,
                    result.complete() && result.values() instanceof ClassCancellationNoticeEvidence preview && preview.target()!=null
                            ? new ClassCancellationNoticeApproval(java.util.UUID.fromString(evidence.evidenceId()),
                                    evidence.planId(), preview.target()) : null);
        }).toList();
        var notices=document.notices().stream().map(notice -> new OutputNotice(notice.choices().isEmpty()?null:authorizationQuery(notice.query()),
                notice.choices().stream().map(choice -> CanonicalReference.from(choice.resource())).distinct().toList(),notice.authorization())).toList();
        var proof=new OutputDocument(2,"output_authorization",document.generation(),document.tokenDigest(),kind,
                document.completionId(),document.completionFingerprint(),scopes,notices);
        turn.completeWithAuthorization(response,mapper.valueToTree(proof),finishedAt);
    }
    private SemanticQuery.StudentTarget authorizationStudent(SemanticQuery.StudentTarget student) {
        return student==null?null:new SemanticQuery.StudentTarget(null,true,student.className());
    }
    private SemanticQuery authorizationQuery(SemanticQuery query) {
        return switch(query) {
            case SemanticQuery.AnnouncementAudience ignored -> new SemanticQuery.AnnouncementAudience(null);
            case SemanticQuery.AnnouncementReaderCount ignored -> new SemanticQuery.AnnouncementReaderCount(null);
            case SemanticQuery.QnaAnswerStatus ignored -> new SemanticQuery.QnaAnswerStatus(null);
            case SemanticQuery.QnaSummary ignored -> new SemanticQuery.QnaSummary(null);
            case SemanticQuery.QnaUnanswered unanswered -> new SemanticQuery.QnaUnanswered(null,unanswered.countOnly());
            case SemanticQuery.QnaCategory ignored -> new SemanticQuery.QnaCategory(null);
            case SemanticQuery.RecentReviews ignored -> new SemanticQuery.RecentReviews();
            case SemanticQuery.ReviewAcademyScope value -> value;
            case SemanticQuery.ReviewPopup ignored -> new SemanticQuery.ReviewPopup();
            case SemanticQuery.ReviewAverageRating ignored -> new SemanticQuery.ReviewAverageRating();
            case SemanticQuery.ReviewDeleteGuard ignored -> new SemanticQuery.ReviewDeleteGuard();
            case SemanticQuery.AnnouncementDraft ignored -> new SemanticQuery.AnnouncementDraft(null,null);
            case SemanticQuery.ActiveCount ignored -> new SemanticQuery.ActiveCount(true);
            case SemanticQuery.AssignmentAtomicRead assignment -> assignment;
            case SemanticQuery.CurrentAccountDetails account -> account;
            case SemanticQuery.CurrentTenantIdentity identity -> identity;
            case SemanticQuery.SchedulePolicy policy -> policy;
            case SemanticQuery.SummaryScopeRequirements requirements -> requirements;
            case SemanticQuery.WeeklyAnalysisRequirements requirements -> requirements;
            case SemanticQuery.ScheduleInputDraft ignored -> new SemanticQuery.ScheduleInputDraft(null,null,null,null);
            case SemanticQuery.SchedulePreview ignored -> new SemanticQuery.SchedulePreview(null,null,null,null);
            case SemanticQuery.CurrentTenantBranding branding -> branding;
            case SemanticQuery.TenantRenameGuard guard -> guard;
            case SemanticQuery.TenantDeletionGuard guard -> guard;
            case SemanticQuery.StaffOnLeave value -> value;
            case SemanticQuery.StaffActivation ignored -> new SemanticQuery.StaffActivation(null);
            case SemanticQuery.StaffTerminationPreview ignored -> new SemanticQuery.StaffTerminationPreview(null);
            case SemanticQuery.ActiveStaffCount ignored -> new SemanticQuery.ActiveStaffCount(true);
            case SemanticQuery.ActiveList ignored -> new SemanticQuery.ActiveList(true,0);
            case SemanticQuery.UnenrolledActiveStudents value -> value;
            case SemanticQuery.WithdrawalsThisMonth value -> value;
            case SemanticQuery.InstructorClasses ignored -> new SemanticQuery.InstructorClasses(null);
            case SemanticQuery.ClassCancellationNoticePreview ignored -> new SemanticQuery.ClassCancellationNoticePreview(null);
            case SemanticQuery.QuestionAuthorCheck ignored -> new SemanticQuery.QuestionAuthorCheck(null);
            case SemanticQuery.ClassAnnouncementsLastWeek ignored -> new SemanticQuery.ClassAnnouncementsLastWeek(null);
            case SemanticQuery.AnnouncementTargetNames ignored -> new SemanticQuery.AnnouncementTargetNames(null);
            case SemanticQuery.AnnouncementGroups ignored -> new SemanticQuery.AnnouncementGroups(null);
            case SemanticQuery.ClassRemovalAnnouncementImpact ignored -> new SemanticQuery.ClassRemovalAnnouncementImpact(null);
            case SemanticQuery.ClassEnrollmentPreview ignored -> new SemanticQuery.ClassEnrollmentPreview(null,null);
            case SemanticQuery.StudentClasses ignored -> new SemanticQuery.StudentClasses(null);
            case SemanticQuery.ClassInstructor ignored -> new SemanticQuery.ClassInstructor(null);
            case SemanticQuery.ClassMembers members -> new SemanticQuery.ClassMembers(null,0,members.countOnly());
            case SemanticQuery.DistinctStudents ignored -> new SemanticQuery.DistinctStudents(List.of());
            case SemanticQuery.FindStudent student -> new SemanticQuery.FindStudent(authorizationStudent(student.student()));
            case SemanticQuery.StudentScores student -> new SemanticQuery.StudentScores(authorizationStudent(student.student()),null,0);
            case SemanticQuery.FindExam ignored -> new SemanticQuery.FindExam(null);
            case SemanticQuery.RelativeClassGradeProjection grade -> new SemanticQuery.RelativeClassGradeProjection(null,null,grade.scale());
            case SemanticQuery.AssignmentSubmissionRate rate -> rate;
            case SemanticQuery.AssignmentUnsubmitted unsubmitted -> unsubmitted;
            case SemanticQuery.AssignmentScoreComparison ignored -> new SemanticQuery.AssignmentScoreComparison(null,null);
            case SemanticQuery.AssignmentUnsubmittedHistory ignored -> new SemanticQuery.AssignmentUnsubmittedHistory(null,null);
            case SemanticQuery.AssignmentRecipientEligibility ignored -> new SemanticQuery.AssignmentRecipientEligibility(null,null,null);
            case SemanticQuery.AssignmentRecipientHistory ignored -> new SemanticQuery.AssignmentRecipientHistory(null,null);
            case SemanticQuery.ExamAndQnaOverview ignored -> new SemanticQuery.ExamAndQnaOverview(null);
            case SemanticQuery.ExamPassRateCoverage ignored -> new SemanticQuery.ExamPassRateCoverage(null);
            case SemanticQuery.ExamRegistrationCheck ignored -> new SemanticQuery.ExamRegistrationCheck(null);
            case SemanticQuery.PurposeExam queryPurpose -> new SemanticQuery.PurposeExam(null,queryPurpose.purpose());
            case SemanticQuery.ExamGradeProjection ignored -> new SemanticQuery.ExamGradeProjection(null,null,null,null,null);
            case SemanticQuery.ExamPassStatus ignored -> new SemanticQuery.ExamPassStatus(null,null);
            case SemanticQuery.OmrJobStatus ignored -> new SemanticQuery.OmrJobStatus(null);
            case SemanticQuery.OmrIdentityLinkPolicy value -> value;
            case SemanticQuery.OmrDuplicatePolicy ignored -> new SemanticQuery.OmrDuplicatePolicy();
            case SemanticQuery.ReportGenerationPreview ignored -> new SemanticQuery.ReportGenerationPreview(null);
            case SemanticQuery.ReportDownload ignored -> new SemanticQuery.ReportDownload(null);
            case SemanticQuery.ExamStatistics ignored -> new SemanticQuery.ExamStatistics(null,List.of(),null);
            case SemanticQuery.FindAssignment ignored -> new SemanticQuery.FindAssignment(null);
            case SemanticQuery.SubmissionStatistics ignored -> new SemanticQuery.SubmissionStatistics(null,null);
        };
    }
}
