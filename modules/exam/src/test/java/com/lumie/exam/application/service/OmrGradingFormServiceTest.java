package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import com.lumie.exam.domain.vo.OmrTemplateCell;
import com.lumie.exam.application.port.out.OmrServicePort.RegisteredLayout;
import java.util.Map;
import com.lumie.exam.domain.vo.OmrTemplateMapping;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OmrGradingFormServiceTest {
    @Test
    void assignmentInputsAndAnswerValidationUseConfirmedCells() {
        var registrations = mock(OmrTemplateRegistrationPersistencePort.class);
        var storage = mock(OmrStoragePort.class);
        var service = new OmrGradingFormService(new OmrGradingFormService.Reader(registrations), storage);
        var form = mock(OmrTemplateRegistration.class);
        var cells = List.of(
                new OmrTemplateCell("PHONE", 10, 10, null, "0", 1, null),
                new OmrTemplateCell("OBJECTIVE", 20, 20, 1, "1", null, null),
                new OmrTemplateCell("OBJECTIVE", 30, 20, 1, "2", null, null),
                new OmrTemplateCell("NUMERIC", 20, 30, 2, "0", null, "ones"),
                new OmrTemplateCell("NUMERIC", 30, 30, 2, "5", null, "ones"));
        var corners = List.of(new OmrTemplateDocument.CornerMark(5, 5, 4, 4),
                new OmrTemplateDocument.CornerMark(95, 5, 4, 4),
                new OmrTemplateDocument.CornerMark(95, 75, 4, 4),
                new OmrTemplateDocument.CornerMark(5, 75, 4, 4));
        when(registrations.findByExamId(42L)).thenReturn(Optional.of(form));
        when(form.getStatus()).thenReturn("CONFIRMED");
        when(form.getConfirmedDocument()).thenReturn(new OmrTemplateDocument(100, 80, cells, List.of(1), null, null, corners));
        when(form.getConfirmedPhoneMapping()).thenReturn(new OmrTemplateMapping(List.of(1,2,3,4,5,6,7,8), List.of()));
        when(form.getConfirmedSourceKey()).thenReturn("blank");
        when(form.getConfirmedSourceDigest()).thenReturn("a".repeat(64));
        var inputs = service.assignmentInput(42L, 2);
        assertThat(inputs.getFirst().choices()).containsExactly("1", "2");
        assertThat(inputs.getLast().digitOptions()).containsExactly(List.of("0", "5"));
        service.validateAssignmentAnswers(42L, 2, Map.of("1", "2", "2", "0"));
        assertThatThrownBy(() -> service.validateAssignmentAnswers(42L, 2, Map.of("1", "2", "2", "9"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.validateAssignmentAnswers(42L, 2, Map.of("1", "2"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.validateAssignmentAnswers(42L, 2, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.validateAssignmentAnswers(42L, 2, Map.of("1", "1", "3", "0"))).isInstanceOf(BusinessException.class);
        var nullAnswer = new java.util.HashMap<>(Map.of("1", "1", "2", "0"));
        nullAnswer.put("2", null);
        assertThatThrownBy(() -> service.validateAssignmentAnswers(42L, 2, nullAnswer)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.assignmentInput(42L, 3)).isInstanceOf(BusinessException.class);
        when(registrations.findByExamId(99L)).thenReturn(Optional.empty());
        assertThat(service.assignmentInput(99L, 2)).isEmpty();
        service.validateAssignmentAnswers(99L, 2, Map.of());
    }
    @Test
    void validatesAllQuestionNumbersAndPreservesZeroWhileFlaggingUnreadableValues() {
        var layout = new RegisteredLayout(100, 100, List.of(
                new OmrTemplateCell("OBJECTIVE", 30, 50, 1, "2", null, null),
                new OmrTemplateCell("NUMERIC", 30, 60, 2, "0", null, "ones")),
                List.of(), "a".repeat(64), List.of());
        var input = new java.util.HashMap<>(Map.of("1", "5", "2", "0"));
        var items = OmrGradingFormService.reviewItems(layout, 2, input);
        assertThat(items.getFirst().state()).isEqualTo("REVIEW");
        assertThat(items.getFirst().value()).isNull();
        assertThat(items.getLast().value()).isEqualTo("0");
        input.put("1", null);
        assertThat(OmrGradingFormService.reviewItems(layout, 2, input).getFirst().state()).isEqualTo("REVIEW");
        assertThatThrownBy(() -> OmrGradingFormService.reviewItems(layout, 2, Map.of("1", "2")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> OmrGradingFormService.reviewItems(layout, 2, Map.of("1", "2", "3", "0")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> OmrGradingFormService.reviewItems(layout, 2, null))
                .isInstanceOf(BusinessException.class);
        var missing = new RegisteredLayout(100, 100, List.of(
                new OmrTemplateCell("OBJECTIVE", 30, 50, 1, "2", null, null)),
                List.of(), "a".repeat(64), List.of());
        assertThatThrownBy(() -> OmrGradingFormService.reviewItems(missing, 2, Map.of("1", "2", "2", "0")))
                .isInstanceOf(BusinessException.class);
    }

    private static final String DIGEST = "1".repeat(64);
    private final OmrTemplateRegistrationPersistencePort registrations =
            mock(OmrTemplateRegistrationPersistencePort.class);
    private final OmrStoragePort storage = mock(OmrStoragePort.class);
    private final OmrGradingFormService.Reader reader = new OmrGradingFormService.Reader(registrations);
    private final OmrGradingFormService service = new OmrGradingFormService(reader, storage);

    @Test
    void missingRegistrationIsLegacyButMissingReferenceCannotBeRead() {
        when(registrations.findByExamId(42L)).thenReturn(Optional.empty());

        assertThat(service.forManualGrading(42L)).isEmpty();
        assertThatThrownBy(() -> service.reference(42L, DIGEST)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(storage);
    }

    @ParameterizedTest
    @ValueSource(strings = {"document", "mapping", "key", "digest", "invalid-digest"})
    void incompleteConfirmationNeverReadsAReference(String missing) {
        var form = mock(OmrTemplateRegistration.class);
        when(registrations.findByExamId(42L)).thenReturn(Optional.of(form));
        when(form.getStatus()).thenReturn("CONFIRMED");
        when(form.getConfirmedDocument())
                .thenReturn(missing.equals("document") ? null : new OmrTemplateDocument(100, 80, List.of(), List.of(), null));
        when(form.getConfirmedPhoneMapping())
                .thenReturn(missing.equals("mapping") ? null
                        : new OmrTemplateMapping(List.of(1, 2, 3, 4, 5, 6, 7, 8), List.of()));
        when(form.getConfirmedSourceKey())
                .thenReturn(missing.equals("key") ? null : "confirmed/image.png");
        when(form.getConfirmedSourceDigest()).thenReturn(switch (missing) {
            case "digest" -> null;
            case "invalid-digest" -> "wrong";
            default -> DIGEST;
        });

        assertThatThrownBy(() -> service.reference(42L, DIGEST)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void requiresAConfirmedVersionAndRejectsWrongDigestBeforeStorageAccess() {
        var form = mock(OmrTemplateRegistration.class);
        when(registrations.findByExamId(42L)).thenReturn(Optional.of(form));

        assertThatThrownBy(() -> service.layout(42L)).isInstanceOf(BusinessException.class);
        when(form.getStatus()).thenReturn("CONFIRMED");
        assertThatThrownBy(() -> service.layout(42L)).isInstanceOf(BusinessException.class);
        var marks = List.of(new OmrTemplateDocument.CornerMark(5, 5, 4, 5),
                new OmrTemplateDocument.CornerMark(95, 5, 4, 5),
                new OmrTemplateDocument.CornerMark(95, 75, 5, 4),
                new OmrTemplateDocument.CornerMark(5, 75, 5, 4));
        when(form.getConfirmedDocument()).thenReturn(
                new OmrTemplateDocument(100, 80, List.of(), List.of(), null,
                        new OmrTemplateDocument.NameBox(0.1, 0.2, 0.3, 0.4), marks));
        when(form.getConfirmedPhoneMapping()).thenReturn(
                new OmrTemplateMapping(List.of(2, 3, 4, 5, 6, 7, 8, 9), List.of(1)));
        when(form.getConfirmedSourceDigest()).thenReturn(DIGEST);
        when(form.getConfirmedSourceKey()).thenReturn("confirmed/image.png");
        when(storage.getObject("confirmed/image.png")).thenReturn(new byte[]{1, 2});
        assertThat(service.layout(42L).cornerMarks()).isEqualTo(marks);
        assertThat(service.layout(42L).phoneColumns()).containsExactly(2, 3, 4, 5, 6, 7, 8, 9);
        assertThatThrownBy(() -> service.reference(42L, "2".repeat(64))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(storage);
        assertThat(service.reference(42L, DIGEST)).containsExactly(1, 2);
        var handwriting = service.forHandwriting(42L);
        assertThat(handwriting.form().reference()).containsExactly(1, 2);
        assertThat(handwriting.nameBox()).isEqualTo(new OmrTemplateDocument.NameBox(0.1, 0.2, 0.3, 0.4));
        assertThat(service.forManualGrading(42L)).hasValueSatisfying(value ->
                assertThat(value.reference()).containsExactly(1, 2));
        when(storage.getObject("confirmed/image.png")).thenReturn(new byte[0], new byte[5 * 1024 * 1024 + 1]);
        assertThatThrownBy(() -> service.reference(42L, DIGEST)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.reference(42L, DIGEST)).isInstanceOf(BusinessException.class);
    }
}
