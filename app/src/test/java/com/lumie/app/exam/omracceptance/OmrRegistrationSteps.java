package com.lumie.app.exam.omracceptance;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.application.service.OmrFormLibraryService;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import com.lumie.exam.domain.vo.OmrTemplateCell;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class OmrRegistrationSteps {
    private static final List<Integer> PHONE_COLUMNS = List.of(1, 2, 3, 4, 5, 6, 7, 8);
    private static final String ORIGINAL_DIGEST = "a".repeat(64);
    private static final String FIRST_REPLACEMENT = "b".repeat(64);
    private static final String LAST_REPLACEMENT = "c".repeat(64);
    private final OmrTemplateDocument original = layout(55);
    private final OmrTemplateDocument replacement = layout(60);
    private OmrTemplateRegistration registration;
    private OmrTemplateRegistration snapshot;

    @Given("a library registration has an analyzed draft and a current version")
    public void confirmedExam() {
        registration = OmrTemplateRegistration.createLibraryForm("수학 OMR");
        long generation = registration.beginAnalysis("original", ORIGINAL_DIGEST);
        registration.completeAnalysis(generation, ORIGINAL_DIGEST, original);
        ReflectionTestUtils.setField(registration, "version", 5L);
    }

    @Given("an academy library form has a confirmed source")
    public void confirmedLibraryForm() {
        registration = OmrTemplateRegistration.createLibraryForm("수학 OMR");
        confirmOriginal();
    }

    @When("an editor with an older version tries to {string}")
    public void staleEdit(String operation) {
        var registrations = mock(OmrTemplateRegistrationPersistencePort.class);
        when(registrations.lockLibraryForm(42L)).thenReturn(Optional.of(registration));
        var service = new OmrFormLibraryService(registrations, mock(com.lumie.exam.application.service.ExamCommandService.class), mock(com.lumie.exam.application.port.out.ExamPersistencePort.class));
        assertThatThrownBy(() -> {
            switch (operation) {
                case "confirm" -> service.confirm(42L, 4L, replacement, PHONE_COLUMNS);
                default -> throw new IllegalArgumentException(operation);
            }
        }).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(CommonErrorCode.OPTIMISTIC_LOCK_CONFLICT));
    }





    @When("the form is used for a new exam and an attempt is made to change it")
    public void changeLibraryForm() {
        snapshot = registration.copyForExam(exam());
        assertThatThrownBy(() -> registration.beginAnalysis("replacement", FIRST_REPLACEMENT))
                .isInstanceOf(BusinessException.class);
    }

    @When("the draft is saved with {string}")
    public void invalidMarking(String marking) {
        var cells = new ArrayList<>(original.cells());
        assertThatThrownBy(() -> {
            cells.add(switch (marking) {
                case "negative coordinate" -> new OmrTemplateCell("OBJECTIVE", -1, 80, 1, "3", null, null);
                case "beyond source dimensions" -> new OmrTemplateCell("OBJECTIVE", 100, 80, 1, "3", null, null);
                case "non-finite coordinate" -> new OmrTemplateCell("OBJECTIVE", Double.NaN, 80, 1, "3", null, null);
                case "duplicate semantic identity" -> new OmrTemplateCell("OBJECTIVE", 40, 80, 1, "1", null, null);
                case "duplicate spatial position" -> new OmrTemplateCell("OBJECTIVE", 20, 55, 1, "3", null, null);
                default -> throw new IllegalArgumentException(marking);
            });
            registration.updateDraft(new OmrTemplateDocument(100, 100, cells, PHONE_COLUMNS, null));
        }).isInstanceOf(BusinessException.class);
        assertThat(registration.getDraftDocument()).isEqualTo(original);
    }

    @When("the editor confirms with {string}")
    public void invalidPhoneArea(String area) {
        var cells = new ArrayList<>(original.cells());
        var sourceColumns = new ArrayList<>(PHONE_COLUMNS);
        var selected = PHONE_COLUMNS;
        switch (area) {
            case "no choice among nine columns" -> {
                sourceColumns.add(9);
                for (int digit = 0; digit < 10; digit++) {
                    cells.add(new OmrTemplateCell("PHONE", 90, digit, null, Integer.toString(digit), 9, null));
                }
                selected = List.of();
            }
            case "a selected column without 0–9" ->
                    cells.removeIf(cell -> Integer.valueOf(8).equals(cell.column()) && "9".equals(cell.value()));
            default -> throw new IllegalArgumentException(area);
        }
        registration = OmrTemplateRegistration.createLibraryForm("수학 OMR");
        long generation = registration.beginAnalysis("original", ORIGINAL_DIGEST);
        registration.completeAnalysis(generation, ORIGINAL_DIGEST,
                new OmrTemplateDocument(100, 100, cells, sourceColumns, null));
        var columns = selected;
        assertThatThrownBy(() -> registration.confirm(columns)).isInstanceOf(BusinessException.class);
        assertThat(registration.getStatus()).isEqualTo("DRAFT");
    }

    @Then("the registration is still unconfirmed")
    public void previousConfirmation() {
        assertThat(registration.getStatus()).isEqualTo("DRAFT");
        assertThat(registration.getConfirmedDocument()).isNull();
    }





    @Then("the exam still has its original confirmed layout and source")
    public void independentSnapshot() {
        assertThat(registration.getConfirmedDocument()).isEqualTo(original);
        assertThat(snapshot.getConfirmedDocument()).isEqualTo(original);
        assertThat(snapshot.getConfirmedSourceKey()).isEqualTo("original");
        assertThat(snapshot.getStatus()).isEqualTo("CONFIRMED");
    }

    private void confirmOriginal() {
        long generation = registration.beginAnalysis("original", ORIGINAL_DIGEST);
        assertThat(registration.completeAnalysis(generation, ORIGINAL_DIGEST, original)).isTrue();
        registration.confirm(PHONE_COLUMNS);
    }

    private static Exam exam() {
        Exam exam = mock(Exam.class);
        when(exam.getTotalQuestions()).thenReturn(1);
        when(exam.getCorrectAnswers()).thenReturn(java.util.Map.of("1", "1"));
        return exam;
    }

    private static OmrTemplateDocument layout(int y) {
        var cells = new ArrayList<OmrTemplateCell>();
        for (int column : PHONE_COLUMNS) {
            for (int digit = 0; digit < 10; digit++) {
                cells.add(new OmrTemplateCell("PHONE", column * 10, digit, null, Integer.toString(digit), column, null));
            }
        }
        cells.add(new OmrTemplateCell("OBJECTIVE", 20, y, 1, "1", null, null));
        cells.add(new OmrTemplateCell("OBJECTIVE", 30, y, 1, "2", null, null));
        return new OmrTemplateDocument(100, 100, cells, PHONE_COLUMNS, null, null, List.of(
                new OmrTemplateDocument.CornerMark(5, 5, 4, 4),
                new OmrTemplateDocument.CornerMark(95, 5, 4, 4),
                new OmrTemplateDocument.CornerMark(95, 95, 4, 4),
                new OmrTemplateDocument.CornerMark(5, 95, 4, 4)));
    }
}
