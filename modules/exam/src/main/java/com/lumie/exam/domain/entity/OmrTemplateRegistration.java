package com.lumie.exam.domain.entity;

import com.lumie.common.domain.TenantScopedEntity;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrTemplateCell;
import com.lumie.exam.domain.vo.OmrIssue;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import com.lumie.exam.domain.vo.OmrTemplateMapping;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.ArrayList;
import java.util.List;

/** Exam-scoped draft and last confirmed blank-OMR layout. */
@Entity
@Table(name = "omr_template_registrations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OmrTemplateRegistration extends TenantScopedEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "exam_id")
    private Exam exam;

    @Column(length = 100)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_form_id")
    private OmrTemplateRegistration sourceForm;

    public String getSourceFormName() {
        return sourceForm == null ? null : sourceForm.getName();
    }

    public OmrTemplateDocument getConfirmedDocument() {
        return sourceForm == null ? confirmedDocument : sourceForm.getConfirmedDocument();
    }

    public OmrTemplateMapping getConfirmedPhoneMapping() {
        return sourceForm == null ? confirmedPhoneMapping : sourceForm.getConfirmedPhoneMapping();
    }

    public String getConfirmedSourceKey() {
        return sourceForm == null ? confirmedSourceKey : sourceForm.getConfirmedSourceKey();
    }

    public String getConfirmedSourceDigest() {
        return sourceForm == null ? confirmedSourceDigest : sourceForm.getConfirmedSourceDigest();
    }

    public static OmrTemplateRegistration createLibraryForm(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 100) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        var value = new OmrTemplateRegistration();
        value.name = name.strip();
        value.status = "NEW";
        return value;
    }

    public OmrTemplateRegistration copyForExam(Exam target) {
        if (exam != null || confirmedDocument == null || confirmedSourceKey == null || confirmedPhoneMapping == null) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        confirmedDocument.requireCornerMarks();
        confirmedDocument.validateForConfirmation(confirmedPhoneMapping.selectedPhoneColumns(), target.getTotalQuestions());
        confirmedDocument.validateAnswerKey(target.getTotalQuestions(), target.getCorrectAnswers());
        var copy = create(target);
        copy.sourceForm = this;
        copy.status = "CONFIRMED";
        return copy;
    }

    @Column(name = "generation", nullable = false)
    private long generation;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "draft_source_key", length = 500)
    private String draftSourceKey;

    @Column(name = "draft_source_digest", length = 64)
    private String draftSourceDigest;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "draft_document", columnDefinition = "jsonb")
    private OmrTemplateDocument draftDocument;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "validation_issues", columnDefinition = "jsonb")
    private List<OmrIssue> validationIssues;

    public void recordIssues(List<OmrIssue> issues) {
        validationIssues = List.copyOf(issues);
    }

    @Column(name = "confirmed_source_key", length = 500)
    private String confirmedSourceKey;

    @Column(name = "confirmed_source_digest", length = 64)
    private String confirmedSourceDigest;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "confirmed_document", columnDefinition = "jsonb")
    private OmrTemplateDocument confirmedDocument;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "confirmed_phone_mapping", columnDefinition = "jsonb")
    private OmrTemplateMapping confirmedPhoneMapping;

    public static OmrTemplateRegistration create(Exam exam) {
        if (exam == null) throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        OmrTemplateRegistration registration = new OmrTemplateRegistration();
        registration.exam = exam;
        registration.status = "NEW";
        return registration;
    }

    public long beginAnalysis(String sourceKey, String sourceDigest) {
        requireMutable();
        if (!"NEW".equals(status) && !"FAILED".equals(status)) {
            throw new BusinessException(ExamErrorCode.OMR_FORM_IMMUTABLE);
        }
        if (sourceKey == null || sourceKey.isBlank() || sourceKey.length() > 500
                || sourceDigest == null || !sourceDigest.matches("[0-9a-f]{64}")) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        generation++;
        status = "ANALYZING";
        draftSourceKey = sourceKey;
        draftSourceDigest = sourceDigest;
        draftDocument = null;
        validationIssues = null;
        return generation;
    }

    public boolean completeAnalysis(long expectedGeneration, String digest, OmrTemplateDocument document) {
        return completeAnalysis(expectedGeneration, digest, document, draftSourceKey, digest);
    }

    public boolean completeAnalysis(long expectedGeneration, String digest, OmrTemplateDocument document,
                                    String printKey, String printDigest) {
        if (!matchesAnalysis(expectedGeneration, digest)) return false;
        if (document == null) throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        draftSourceKey = printKey;
        draftSourceDigest = printDigest;
        draftDocument = document;
        status = "DRAFT";
        return true;
    }

    public boolean failAnalysis(long expectedGeneration, String digest) {
        if (!matchesAnalysis(expectedGeneration, digest)) return false;
        status = "FAILED";
        return true;
    }



    public void updateDraft(OmrTemplateDocument document) {
        draftDocument = editedDraft(document);
    }

    public OmrTemplateDocument editedDraft(OmrTemplateDocument document) {
        requireMutable();
        if (!"DRAFT".equals(status) || document == null || draftDocument == null
                || document.width() != draftDocument.width() || document.height() != draftDocument.height()
                || document.cells().size() != draftDocument.cells().size()
                || !document.sourcePhoneColumns().equals(draftDocument.sourcePhoneColumns())
                || !java.util.Objects.equals(document.suggestedPhoneExcludedColumn(), draftDocument.suggestedPhoneExcludedColumn())) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        var edited = new ArrayList<OmrTemplateCell>(document.cells().size());
        for (int index = 0; index < document.cells().size(); index++) {
            var before = draftDocument.cells().get(index);
            var after = document.cells().get(index);
            if (!after.semanticKey().equals(before.semanticKey())) {
                throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
            }
            edited.add(before.at(after.x(), after.y()));
        }
        return new OmrTemplateDocument(document.width(), document.height(), edited,
                document.sourcePhoneColumns(), document.suggestedPhoneExcludedColumn(), draftDocument.nameBox(), draftDocument.cornerMarks());
    }

    public void confirm(List<Integer> selectedPhoneColumns) {
        if (!"DRAFT".equals(status) || draftDocument == null || draftSourceKey == null) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        draftDocument.validateForConfirmation(selectedPhoneColumns,
                exam == null ? draftDocument.questionCount() : exam.getTotalQuestions());
        draftDocument.requireCornerMarks();
        confirmedPhoneMapping = OmrTemplateMapping.confirm(draftDocument.sourcePhoneColumns(), selectedPhoneColumns);
        confirmedDocument = new OmrTemplateDocument(
                draftDocument.width(), draftDocument.height(),
                draftDocument.cells().stream()
                        .filter(cell -> !"PHONE".equals(cell.kind()) || selectedPhoneColumns.contains(cell.column()))
                        .toList(),
                selectedPhoneColumns, null, draftDocument.nameBox(), draftDocument.cornerMarks());
        draftDocument = confirmedDocument;
        confirmedSourceKey = draftSourceKey;
        confirmedSourceDigest = draftSourceDigest;
        validationIssues = null;
        status = "CONFIRMED";
    }

    private boolean matchesAnalysis(long expectedGeneration, String digest) {
        return "ANALYZING".equals(status) && expectedGeneration == generation
                && draftSourceDigest != null && draftSourceDigest.equals(digest);
    }

    private void requireMutable() {
        if (sourceForm != null || (exam == null && confirmedDocument != null)) {
            throw new BusinessException(ExamErrorCode.OMR_FORM_IMMUTABLE);
        }
    }
}
