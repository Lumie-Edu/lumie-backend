package com.lumie.exam.domain.entity;

import com.lumie.common.domain.TenantScopedEntity;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrGradingStatus;
import com.lumie.exam.domain.vo.OmrQualityReviewStatus;
import com.lumie.exam.domain.vo.OmrReconciliationStatus;
import com.lumie.exam.domain.vo.OmrHandwritingSuggestions;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "omr_submissions", uniqueConstraints = @UniqueConstraint(columnNames = {"job_id", "image_index"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OmrSubmission extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Version
    @Column(nullable = false)
    private Long version;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "exam_id", nullable = false)
    private Exam exam;

    @Column(name = "job_id", nullable = false)
    private Long jobId;

    @Column(name = "image_index", nullable = false)
    private Integer imageIndex;

    @Column(name = "batch_accepted_at", nullable = false, updatable = false)
    private Instant batchAcceptedAt;

    @Column(name = "source_image_key", nullable = false, length = 500)
    private String sourceImageKey;

    @Column(name = "omr_image_key", length = 500)
    private String omrImageKey;

    @Column(name = "image_sha256", length = 64)
    private String imageSha256;

    @Column(name = "ocr_phone_number", length = 20)
    private String ocrPhoneNumber;

    @Column(name = "reconciliation_phone_number", length = 20)
    private String reconciliationPhoneNumber;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "handwriting_suggestions", columnDefinition = "jsonb")
    private OmrHandwritingSuggestions handwritingSuggestions;

    @Column(name = "matched_student_id")
    private Long matchedStudentId;

    @Column(name = "total_score")
    private Integer totalScore;

    @Column(name = "grade")
    private Integer grade;

    @Enumerated(EnumType.STRING)
    @Column(name = "grading_status", nullable = false, length = 20)
    private OmrGradingStatus gradingStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "reconciliation_status", length = 20)
    private OmrReconciliationStatus reconciliationStatus;

    @Column(name = "reconciliation_reason", length = 100)
    private String reconciliationReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "quality_review_status", length = 8)
    private OmrQualityReviewStatus qualityReviewStatus;

    @Column(name = "quality_reviewed_at")
    private Instant qualityReviewedAt;

    @OneToMany(mappedBy = "omrSubmission", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("questionNumber ASC")
    private List<OmrSubmissionQuestion> questions = new ArrayList<>();

    private OmrSubmission(Exam exam, Long jobId, int imageIndex, String sourceImageKey, Instant batchAcceptedAt) {
        this.exam = exam;
        this.jobId = jobId;
        this.imageIndex = imageIndex;
        this.sourceImageKey = sourceImageKey;
        this.batchAcceptedAt = batchAcceptedAt;
        this.gradingStatus = OmrGradingStatus.PENDING;
    }

    public static OmrSubmission pending(
            Exam exam, Long jobId, int imageIndex, String sourceImageKey, Instant batchAcceptedAt) {
        return new OmrSubmission(exam, jobId, imageIndex, sourceImageKey, batchAcceptedAt);
    }

    public boolean canSuggestHandwriting() {
        return gradingStatus == OmrGradingStatus.SUCCEEDED
                && reconciliationStatus == OmrReconciliationStatus.UNMATCHED && matchedStudentId == null;
    }

    public void requestHandwritingSuggestions() {
        if (canSuggestHandwriting() && handwritingSuggestions == null) {
            handwritingSuggestions = OmrHandwritingSuggestions.pending();
        }
    }

    public void finishHandwritingSuggestions(OmrHandwritingSuggestions result) {
        if (canSuggestHandwriting() && handwritingSuggestions != null
                && handwritingSuggestions.status() == OmrHandwritingSuggestions.Status.PENDING) {
            handwritingSuggestions = result;
        }
    }

    public void complete(String phoneNumber, int score, Integer grade, String permanentImageKey,
                         List<OmrSubmissionQuestion> gradedQuestions) {
        complete(phoneNumber, score, grade, permanentImageKey, null, gradedQuestions);
    }

    public void complete(String phoneNumber, int score, Integer grade, String permanentImageKey,
                         String imageSha256, List<OmrSubmissionQuestion> gradedQuestions) {
        this.gradingStatus = OmrGradingStatus.SUCCEEDED;
        this.ocrPhoneNumber = phoneNumber;
        this.totalScore = score;
        this.grade = grade;
        this.omrImageKey = permanentImageKey;
        setImageSha256(imageSha256);
        this.questions.clear();
        gradedQuestions.forEach(this::addQuestion);
    }

    public boolean setImageSha256(String imageSha256) {
        if (imageSha256 == null) return false;
        if (gradingStatus != OmrGradingStatus.SUCCEEDED || omrImageKey == null
                || !imageSha256.matches("[0-9a-f]{64}")) {
            throw new BusinessException(ExamErrorCode.OMR_GRADING_FAILED,
                    "An image fingerprint requires a completed OMR and a SHA-256 digest.");
        }
        if (this.imageSha256 != null) return false;
        this.imageSha256 = imageSha256;
        return true;
    }

    public void regrade(List<QuestionRegrade> updates, Integer newGrade) {
        if (gradingStatus != OmrGradingStatus.SUCCEEDED || questions.size() != updates.size()) {
            throw new BusinessException(ExamErrorCode.INVALID_ANSWER_DATA,
                    "Only complete OMR submissions can be regraded.");
        }
        java.util.Map<Integer, QuestionRegrade> byNumber = new java.util.HashMap<>();
        for (QuestionRegrade update : updates) {
            if (byNumber.putIfAbsent(update.questionNumber(), update) != null) {
                throw new BusinessException(ExamErrorCode.INVALID_ANSWER_DATA,
                        "OMR submission contains duplicate question numbers.");
            }
        }
        int recalculatedTotal = 0;
        for (OmrSubmissionQuestion question : questions) {
            QuestionRegrade update = byNumber.get(question.getQuestionNumber());
            if (update == null) {
                throw new BusinessException(ExamErrorCode.INVALID_ANSWER_DATA,
                        "OMR submission question numbers are incomplete.");
            }
            question.regrade(update.correctAnswer(), update.maxScore(), update.questionType());
            recalculatedTotal += question.getEarnedScore();
        }
        if (byNumber.size() != questions.size()) {
            throw new BusinessException(ExamErrorCode.INVALID_ANSWER_DATA,
                    "OMR submission contains duplicate question numbers.");
        }
        this.totalScore = recalculatedTotal;
        this.grade = newGrade;
    }

    public void fail(String reason) {
        this.gradingStatus = OmrGradingStatus.FAILED;
        this.reconciliationReason = reason;
    }

    public void markUnmatched(String reason) {
        this.matchedStudentId = null;
        this.reconciliationStatus = OmrReconciliationStatus.UNMATCHED;
        this.reconciliationReason = reason;
    }

    public void markMatched(Long studentId) {
        this.matchedStudentId = studentId;
        this.reconciliationStatus = OmrReconciliationStatus.MATCHED;
        this.reconciliationReason = null;
    }

    public void markAmbiguous() {
        this.matchedStudentId = null;
        this.reconciliationStatus = OmrReconciliationStatus.AMBIGUOUS;
        this.reconciliationReason = "MULTIPLE_SUBMISSIONS_FOR_PHONE";
    }

    public void reject(String reason) {
        this.matchedStudentId = null;
        this.reconciliationStatus = OmrReconciliationStatus.REJECTED;
        this.reconciliationReason = reason;
    }

    public void correctPhone(String phoneNumber) {
        this.reconciliationPhoneNumber = phoneNumber;
        this.matchedStudentId = null;
        this.reconciliationStatus = OmrReconciliationStatus.UNMATCHED;
        this.reconciliationReason = null;
    }

    public String getEffectivePhoneNumber() {
        return reconciliationPhoneNumber != null ? reconciliationPhoneNumber : ocrPhoneNumber;
    }

    public void setQualityReviewStatus(OmrQualityReviewStatus status, Instant reviewedAt) {
        if (gradingStatus != OmrGradingStatus.SUCCEEDED || omrImageKey == null) {
            throw new BusinessException(ExamErrorCode.OMR_IMAGE_NOT_FOUND,
                    "채점이 완료된 OMR 이미지에만 검수 상태를 지정할 수 있습니다.");
        }
        if (qualityReviewStatus == status) {
            return;
        }
        qualityReviewStatus = status;
        qualityReviewedAt = reviewedAt;
    }

    public boolean isNewerThan(OmrSubmission other) {
        if (other == null) {
            return true;
        }
        int batchOrder = this.batchAcceptedAt.compareTo(other.batchAcceptedAt);
        return batchOrder > 0 || (batchOrder == 0 && this.imageIndex > other.imageIndex);
    }

    private void addQuestion(OmrSubmissionQuestion question) {
        this.questions.add(question);
        question.setOmrSubmission(this);
    }

    public record QuestionRegrade(int questionNumber, String correctAnswer, int maxScore, String questionType) {}
}
