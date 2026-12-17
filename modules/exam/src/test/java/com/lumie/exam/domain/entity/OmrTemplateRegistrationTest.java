package com.lumie.exam.domain.entity;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.vo.OmrTemplateCell;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class OmrTemplateRegistrationTest {
    @Test
    void confirmationRemovesExcludedPhoneBubblesFromStoredDocumentsAndExamCopy() {
        var initial = validDraft();
        var cells = new ArrayList<>(initial.cells());
        cells.add(new OmrTemplateCell("PHONE", 90, 20, null, "0", 9, null));
        var draft = new OmrTemplateDocument(100, 100, cells,
                List.of(1, 2, 3, 4, 5, 6, 7, 8, 9), 9, null, initial.cornerMarks());
        var form = OmrTemplateRegistration.createLibraryForm("원본");
        form.beginAnalysis("source", "a".repeat(64));
        form.completeAnalysis(1, "a".repeat(64), draft);

        form.confirm(initial.sourcePhoneColumns());

        assertThat(form.getConfirmedDocument()).isEqualTo(initial);
        assertThat(form.getDraftDocument()).isEqualTo(initial);
        assertThat(form.getConfirmedPhoneMapping().excludedPhoneColumns()).containsExactly(9);
        assertThat(form.copyForExam(exam()).getConfirmedDocument()).isEqualTo(initial);
        assertThat(form.getConfirmedSourceKey()).isEqualTo("source");
    }

    @Test
    void keepsMeasuredSizeWhenClientOnlyReturnsCoordinates() {
        var original = validDraft();
        var measured = new com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerCell(
                "objective", 20, 50, "1", 1, null, null, 6, 8).toCell();
        var cells = new ArrayList<>(original.cells());
        cells.set(80, measured);
        var form = OmrTemplateRegistration.createLibraryForm("양식");
        form.beginAnalysis("source", "a".repeat(64));
        form.completeAnalysis(1, "a".repeat(64), new OmrTemplateDocument(
                100, 100, cells, original.sourcePhoneColumns(), null, null, original.cornerMarks()));
        form.updateDraft(original);
        form.confirm(original.sourcePhoneColumns());
        assertThat(form.copyForExam(exam()).getConfirmedDocument().cells().get(80)).isEqualTo(measured);
        assertThatThrownBy(() -> new OmrTemplateCell("OBJECTIVE", 20, 50, 1, "1", null, null, -1, 8))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void preservesServerMeasuredCornersAcrossEditsConfirmationAndExamLink() throws Exception {
        var original = validDraft();
        var marks = List.of(
                new OmrTemplateDocument.CornerMark(5, 5, 4, 6),
                new OmrTemplateDocument.CornerMark(95, 5, 4, 6),
                new OmrTemplateDocument.CornerMark(95, 94, 6, 4),
                new OmrTemplateDocument.CornerMark(5, 91, 6, 4));
        var stored = new OmrTemplateDocument(100, 100, original.cells(),
                original.sourcePhoneColumns(), null, null, marks);
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var form = OmrTemplateRegistration.createLibraryForm("양식");
        form.beginAnalysis("source", "a".repeat(64));
        form.completeAnalysis(1, "a".repeat(64),
                mapper.readValue(mapper.writeValueAsBytes(stored), OmrTemplateDocument.class));
        form.updateDraft(original);
        form.confirm(original.sourcePhoneColumns());
        assertThat(form.copyForExam(exam()).getConfirmedDocument().cornerMarks()).isEqualTo(marks);
        assertThatThrownBy(() -> new OmrTemplateDocument(100, 100, original.cells(),
                original.sourcePhoneColumns(), null, null, marks.reversed())).isInstanceOf(BusinessException.class);
    }

    @Test
    void registrationWithoutGeometryMustBeReplaced() {
        var draft = validDraft();
        var form = OmrTemplateRegistration.createLibraryForm("양식");
        form.beginAnalysis("source", "a".repeat(64));
        form.completeAnalysis(1, "a".repeat(64), new OmrTemplateDocument(
                100, 100, draft.cells(), draft.sourcePhoneColumns(), null));
        assertThatThrownBy(() -> form.confirm(draft.sourcePhoneColumns()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode())
                        .isEqualTo(com.lumie.exam.domain.exception.ExamErrorCode.OMR_REGISTRATION_REQUIRED));
    }

    private Exam exam() {
        Exam exam = mock(Exam.class);
        org.mockito.Mockito.when(exam.getTotalQuestions()).thenReturn(1);
        org.mockito.Mockito.when(exam.getCorrectAnswers()).thenReturn(java.util.Map.of("1", "1"));
        return exam;
    }

    private OmrTemplateDocument validDraft() {
        List<OmrTemplateCell> cells = new ArrayList<>();
        for (int column = 1; column <= 8; column++) {
            for (int digit = 0; digit < 10; digit++) {
                cells.add(new OmrTemplateCell("PHONE", column * 10, 20 + digit, null, Integer.toString(digit), column, null));
            }
        }
        cells.add(new OmrTemplateCell("OBJECTIVE", 20, 50, 1, "1", null, null));
        cells.add(new OmrTemplateCell("OBJECTIVE", 30, 50, 1, "2", null, null));
        return new OmrTemplateDocument(100, 100, cells, List.of(1, 2, 3, 4, 5, 6, 7, 8), null, null, List.of(
                new OmrTemplateDocument.CornerMark(5, 5, 4, 4),
                new OmrTemplateDocument.CornerMark(95, 5, 4, 4),
                new OmrTemplateDocument.CornerMark(95, 95, 4, 4),
                new OmrTemplateDocument.CornerMark(5, 95, 4, 4)));
    }

    @Test
    void examReferencesImmutableLibraryForm() {
        var form = OmrTemplateRegistration.createLibraryForm("수학 양식");
        var initial = validDraft();
        form.beginAnalysis("academy/omr/library/original.png", "a".repeat(64));
        form.completeAnalysis(1, "a".repeat(64), initial);
        form.confirm(initial.sourcePhoneColumns());

        var exam = exam();
        var snapshot = form.copyForExam(exam);
        assertThatThrownBy(() -> form.beginAnalysis("replacement", "b".repeat(64)))
                .isInstanceOf(BusinessException.class);
        assertThat(snapshot.getSourceForm()).isSameAs(form);
        assertThat(snapshot.getSourceFormName()).isEqualTo("수학 양식");

        assertThat(snapshot.getExam()).isSameAs(exam);
        assertThat(snapshot.getName()).isNull();
        assertThat(snapshot.getConfirmedDocument()).isEqualTo(initial);
        assertThat(snapshot.getConfirmedSourceKey()).endsWith("original.png");
        assertThat(form.getConfirmedSourceKey()).endsWith("original.png");
    }

    @Test
    void libraryFormCopyRejectsUnconfirmedFormsAndIncompleteExamCoverage() {
        var form = OmrTemplateRegistration.createLibraryForm("수학 양식");
        var exam = exam();
        assertThatThrownBy(() -> form.copyForExam(exam)).isInstanceOf(BusinessException.class);

        var draft = validDraft();
        form.beginAnalysis("source", "a".repeat(64));
        form.completeAnalysis(1, "a".repeat(64), draft);
        form.confirm(draft.sourcePhoneColumns());
        org.mockito.Mockito.when(exam.getTotalQuestions()).thenReturn(2);
        assertThatThrownBy(() -> form.copyForExam(exam)).isInstanceOf(BusinessException.class);
    }

    @Test
    void lateAnalysisCannotReplaceTheNewerSourceDraft() {
        OmrTemplateRegistration registration = OmrTemplateRegistration.create(exam());
        registration.beginAnalysis("source-one", "a".repeat(64));
        registration.failAnalysis(1, "a".repeat(64));
        registration.beginAnalysis("source-two", "b".repeat(64));

        assertThat(registration.completeAnalysis(1, "a".repeat(64), validDraft())).isFalse();
        assertThat(registration.getDraftDocument()).isNull();
        assertThat(registration.completeAnalysis(2, "b".repeat(64), validDraft())).isTrue();
        assertThat(registration.getDraftDocument()).isEqualTo(validDraft());
    }



    @Test
    void incompleteOrUnreviewedDraftCannotBeConfirmed() {
        OmrTemplateRegistration registration = OmrTemplateRegistration.create(exam());
        registration.beginAnalysis("source-one", "a".repeat(64));
        assertThatThrownBy(() -> registration.confirm(List.of(1, 2, 3, 4, 5, 6, 7, 8)))
                .isInstanceOf(BusinessException.class);
    }
    @Test
    void lateCallbackWithSameDigestButOlderGenerationIsIgnored() {
        OmrTemplateRegistration registration = OmrTemplateRegistration.create(exam());
        registration.beginAnalysis("source-one", "a".repeat(64));
        registration.failAnalysis(1, "a".repeat(64));
        registration.beginAnalysis("source-one", "a".repeat(64));
        assertThat(registration.completeAnalysis(1, "a".repeat(64), validDraft())).isFalse();
        assertThat(registration.getDraftDocument()).isNull();
        assertThat(registration.completeAnalysis(2, "a".repeat(64), validDraft())).isTrue();
    }
    @Test
    void editedDraftCannotChangeSourceImageDimensions() {
        OmrTemplateRegistration registration = OmrTemplateRegistration.create(exam());
        registration.beginAnalysis("source-one", "a".repeat(64));
        registration.completeAnalysis(1, "a".repeat(64), validDraft());
        var changedDimensions = new OmrTemplateDocument(200, 100, validDraft().cells(), validDraft().sourcePhoneColumns(), null);
        assertThatThrownBy(() -> registration.updateDraft(changedDimensions)).isInstanceOf(BusinessException.class);
    }


}
