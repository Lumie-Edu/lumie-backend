package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.OmrServicePort;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.exception.OmrValidationException;
import com.lumie.exam.domain.vo.OmrIssue;
import com.lumie.exam.domain.vo.OmrTemplateCell;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OmrFormLibraryServiceTest {
    private final OmrTemplateRegistrationPersistencePort forms = mock(OmrTemplateRegistrationPersistencePort.class);
    private final ExamCommandService exams = mock(ExamCommandService.class);
    private final ExamPersistencePort examPersistence = mock(ExamPersistencePort.class);
    private final OmrFormLibraryService service = new OmrFormLibraryService(forms, exams, examPersistence);

    @Test
    void staleVersionPreventsDeletingConfirmingAndCreatingAnExam() {
        var form = confirmedForm();
        when(forms.lockLibraryForm(7L)).thenReturn(Optional.of(form));

        assertThatThrownBy(() -> service.delete(7L, 3L))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(CommonErrorCode.OPTIMISTIC_LOCK_CONFLICT));
        assertThatThrownBy(() -> service.confirm(7L, 3L, form.getConfirmedDocument(), List.of()))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(CommonErrorCode.OPTIMISTIC_LOCK_CONFLICT));
        assertThatThrownBy(() -> service.createExam(7L, 3L, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(CommonErrorCode.OPTIMISTIC_LOCK_CONFLICT));
        verifyNoInteractions(exams, examPersistence);
        assertThat(form.getStatus()).isEqualTo("CONFIRMED");
    }

    @Test
    void confirmedFormRejectsReanalysisAndKeepsItsOriginalImage() {
        var form = confirmedForm();
        when(forms.findLibraryForm(7L)).thenReturn(Optional.of(form));
        var original = form.getConfirmedDocument();
        assertThatThrownBy(() -> form.beginAnalysis("replacement.png", "b".repeat(64)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.OMR_FORM_IMMUTABLE));
        assertThat(service.imageKey(7L, true)).isEqualTo("original.png");
        assertThat(service.detail(7L).confirmedDocument()).isEqualTo(original);
    }

    @Test
    void cannotReadAFormOutsideTheTenantScopedLookup() {
        assertThatThrownBy(() -> service.detail(8L)).isInstanceOfSatisfying(
                BusinessException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.TEMPLATE_NOT_FOUND));
    }

    @Test
    void staleOrAlreadyConfirmedRequestSkipsWorkerValidation() {
        var form = confirmedForm();
        when(forms.findLibraryForm(7L)).thenReturn(Optional.of(form));
        var storage = mock(OmrStoragePort.class);
        var grading = mock(OmrServicePort.class);
        var validation = new OmrFormValidationService(service, storage, grading);
        validation.check(7L, 3L, null, List.of());
        validation.check(7L, 4L, null, List.of());
        verifyNoInteractions(storage, grading);
    }

    @Test
    void validateOriginalImageAndReturnCellIssuesBeforeConfirmation() {
        var form = draftForm();
        when(forms.findLibraryForm(7L)).thenReturn(Optional.of(form));
        var storage = mock(OmrStoragePort.class);
        var grading = mock(OmrServicePort.class);
        var validation = new OmrFormValidationService(service, storage, grading);
        var document = form.getDraftDocument();
        var columns = document.sourcePhoneColumns();
        byte[] image = {1, 2};
        when(storage.getObject("original.png")).thenReturn(image);
        var issues = List.of(new OmrIssue("OVERLAP", 1, null, 80));
        when(grading.validateForm(image, "academy-a", "a".repeat(64), document, columns))
                .thenReturn(issues).thenReturn(List.of());
        TenantContextHolder.setTenant("academy-a");
        try {
            assertThatThrownBy(() -> validation.check(7L, 4L, document, columns))
                    .isInstanceOfSatisfying(OmrValidationException.class, error -> {
                        assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.OMR_VALIDATION_FAILED);
                        assertThat(error.extensionProperties()).containsEntry("issues", issues);
                    });
            validation.check(7L, 4L, document, columns);
            assertThat(form.getStatus()).isEqualTo("DRAFT");
        } finally {
            TenantContextHolder.clear();
        }
    }

    private static OmrTemplateRegistration confirmedForm() {
        var form = draftForm();
        form.confirm(form.getDraftDocument().sourcePhoneColumns());
        return form;
    }

    private static OmrTemplateRegistration draftForm() {
        var form = OmrTemplateRegistration.createLibraryForm("수학 OMR");
        ReflectionTestUtils.setField(form, "version", 4L);
        var cells = new ArrayList<OmrTemplateCell>();
        for (int column = 1; column <= 8; column++) {
            for (int digit = 0; digit < 10; digit++) {
                cells.add(new OmrTemplateCell("PHONE", column * 10, digit, null, Integer.toString(digit), column, null));
            }
        }
        cells.add(new OmrTemplateCell("OBJECTIVE", 10, 20, 1, "1", null, null));
        cells.add(new OmrTemplateCell("OBJECTIVE", 20, 20, 1, "2", null, null));
        var document = new OmrTemplateDocument(100, 100, cells, List.of(1, 2, 3, 4, 5, 6, 7, 8), null, null, List.of(
                new OmrTemplateDocument.CornerMark(5, 5, 4, 4),
                new OmrTemplateDocument.CornerMark(95, 5, 4, 4),
                new OmrTemplateDocument.CornerMark(95, 95, 4, 4),
                new OmrTemplateDocument.CornerMark(5, 95, 4, 4)));
        form.beginAnalysis("original.png", "a".repeat(64));
        form.completeAnalysis(1, "a".repeat(64), document);
        return form;
    }
}
