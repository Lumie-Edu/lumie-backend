package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamResultChangedEvent;
import com.lumie.exam.application.dto.request.UpdateExamRequest;
import com.lumie.exam.application.dto.response.ExamResponse;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.ExamResult;
import com.lumie.exam.domain.entity.QuestionResult;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExamCommandServiceTest {
    @Mock ExamPersistencePort examRepository;
    @Mock OmrTemplateRegistrationPersistencePort omrForms;
    @Mock ExamResultPersistencePort resultRepository;
    @Spy GradeCalculator gradeCalculator;
    @Mock ApplicationEventPublisher eventPublisher;
    @InjectMocks ExamCommandService service;

    @Test
    void assignmentExamLocksAndCopiesOnlyConfirmedForm() {
        var request = new com.lumie.exam.application.dto.request.CreateExamRequest(
                "시험", ExamCategory.GRADED, GradingType.ABSOLUTE, GradeScale.NINE_GRADE,
                1, Map.of("1", "1"), Map.of("1", 2), Map.of("1", "객관식"), null);
        var source = org.mockito.Mockito.mock(com.lumie.exam.domain.entity.OmrTemplateRegistration.class);
        var copy = org.mockito.Mockito.mock(com.lumie.exam.domain.entity.OmrTemplateRegistration.class);
        when(examRepository.save(any(Exam.class))).thenAnswer(inv -> {
            Exam exam = inv.getArgument(0);
            org.springframework.test.util.ReflectionTestUtils.setField(exam, "id", 42L);
            return exam;
        });
        when(omrForms.lockLibraryForm(7L)).thenReturn(Optional.of(source));
        when(source.getStatus()).thenReturn("CONFIRMED", "DRAFT");
        when(source.copyForExam(any(Exam.class))).thenReturn(copy);
        assertThat(service.createAssignmentExam(request, 7L)).isEqualTo(42L);
        org.mockito.Mockito.verify(omrForms).save(copy);
        assertThatThrownBy(() -> service.createAssignmentExam(request, 7L)).isInstanceOf(BusinessException.class);
        assertThat(service.createAssignmentExam(request, null)).isEqualTo(42L);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void changingCutoffReprojectsExistingPassFailResult() {
        TenantContextHolder.setTenant("test-academy");
        TenantContextHolder.setTenantId(101L);
        Exam exam = passFailExam();
        ExamResult result = ExamResult.create(exam, 7L, 6);
        result.assignGrade(-1);
        result.addQuestionResult(QuestionResult.create(1, "1", "1", 6));
        when(examRepository.findById(1L)).thenReturn(Optional.of(exam));
        when(resultRepository.findByExamId(1L)).thenReturn(List.of(result));
        when(examRepository.save(exam)).thenReturn(exam);

        service.updateExam(1L, new UpdateExamRequest(null, null, null, null,
                null, null, null, null, 7));

        assertThat(exam.getPassScore()).isEqualTo(7);
        assertThat(result.getGrade()).isNull();
        ArgumentCaptor<ExamResultChangedEvent> events = ArgumentCaptor.forClass(ExamResultChangedEvent.class);
        verify(eventPublisher).publishEvent(events.capture());
        assertThat(events.getValue().passed()).isFalse();
        assertThat(events.getValue().score()).isEqualTo(6);
        assertThat(events.getValue().answers()).containsEntry("1", "1");
        assertThat(events.getValue().grade()).isNull();
    }

    @Test
    void changingPassFailExamToGradedIsRejectedWithoutChangingResults() {
        Exam exam = passFailExam();
        ExamResult result = ExamResult.create(exam, 7L, 6);
        result.assignGrade(-1);
        QuestionResult question = QuestionResult.create(1, "1", "1", 6);
        result.addQuestionResult(question);
        when(examRepository.findById(1L)).thenReturn(Optional.of(exam));

        assertThatThrownBy(() -> service.updateExam(1L, new UpdateExamRequest(null, ExamCategory.GRADED, null, null,
                null, null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));

        assertThat(exam.getCategory()).isEqualTo(ExamCategory.PASS_FAIL);
        assertThat(result.getGrade()).isEqualTo(-1);
        assertThat(result.getTotalScore()).isEqualTo(6);
        assertThat(question.getSelectedChoice()).isEqualTo("1");
        assertThat(question.getEarnedScore()).isEqualTo(6);
        verifyNoInteractions(resultRepository, eventPublisher);
        verify(examRepository, never()).save(any());
    }

    @Test
    void changingGradedExamToPassFailIsRejectedWithoutResults() {
        Exam exam = gradedExam();
        when(examRepository.findById(1L)).thenReturn(Optional.of(exam));

        assertThatThrownBy(() -> service.updateExam(1L, new UpdateExamRequest(null, ExamCategory.PASS_FAIL, null, null,
                null, null, null, null, 80)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));

        assertThat(exam.getCategory()).isEqualTo(ExamCategory.GRADED);
        verifyNoInteractions(resultRepository, eventPublisher);
        verify(examRepository, never()).save(any());
    }

    @Test
    void passFailExamDoesNotStoreOrExposeAcademicSettings() {
        Exam exam = passFailExam();

        assertThat(exam.getGradingType()).isNull();
        assertThat(exam.getGradeScale()).isNull();
        assertThat(ExamResponse.from(exam).gradingType()).isNull();
        assertThat(ExamResponse.from(exam).gradeScale()).isNull();
        assertThat(ExamResponse.from(exam).passScore()).isEqualTo(5);
    }

    @Test
    void gradedExamDoesNotStoreOrExposePassFailCutoff() {
        Exam exam = gradedExam();

        assertThat(exam.getPassScore()).isNull();
        assertThat(ExamResponse.from(exam).passScore()).isNull();
        assertThat(ExamResponse.from(exam).gradingType()).isEqualTo(GradingType.ABSOLUTE);
    }

    @Test
    void gradedExamWithoutConfigurationUsesServerDefaults() {
        Exam exam = Exam.create("등급제", ExamCategory.GRADED, null, null,
                1, Map.of("1", "1"), Map.of("1", 10), Map.of("1", "CHOICE"), 5);

        assertThat(exam.getGradingType()).isEqualTo(GradingType.ABSOLUTE);
        assertThat(exam.getGradeScale()).isEqualTo(GradeScale.NINE_GRADE);
        assertThat(exam.getPassScore()).isNull();
    }

    @Test
    void passFailAcademicSettingsUpdateIsRejected() {
        Exam exam = passFailExam();
        when(examRepository.findById(1L)).thenReturn(Optional.of(exam));

        assertThatThrownBy(() -> service.updateExam(1L, new UpdateExamRequest(null, null, GradingType.RELATIVE,
                null, null, null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));
        verify(examRepository, never()).save(any());
    }

    @Test
    void gradedPassFailCutoffUpdateIsRejected() {
        Exam exam = gradedExam();
        when(examRepository.findById(1L)).thenReturn(Optional.of(exam));

        assertThatThrownBy(() -> service.updateExam(1L, new UpdateExamRequest(null, null, null,
                null, null, null, null, null, 80)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));
        verify(examRepository, never()).save(any());
    }

    @Test
    void switchingToRelativeGradeClearsStoredAbsoluteGradeAndComputesOnRead() {
        Exam exam = gradedExam();
        ExamResult high = ExamResult.create(exam, 7L, 90);
        ExamResult low = ExamResult.create(exam, 8L, 60);
        high.assignGrade(1);
        low.assignGrade(4);
        when(examRepository.findById(1L)).thenReturn(Optional.of(exam));
        when(resultRepository.findByExamId(1L)).thenReturn(List.of(high, low));
        when(examRepository.save(exam)).thenReturn(exam);

        service.updateExam(1L, new UpdateExamRequest(null, null, GradingType.RELATIVE, null,
                null, null, null, null, null));

        assertThat(high.getGrade()).isNull();
        assertThat(low.getGrade()).isNull();
        assertThat(high.getTotalScore()).isEqualTo(90);
        assertThat(low.getTotalScore()).isEqualTo(60);
        assertThat(gradeCalculator.resolveStoredOrRelativeGrade(exam, high, List.of(90, 60))).isEqualTo(1);
        assertThat(gradeCalculator.resolveStoredOrRelativeGrade(exam, low, List.of(90, 60))).isEqualTo(5);
    }

    @Test
    void changingAnswerKeyWithResultsIsRejected() {
        Exam exam = passFailExam();
        when(examRepository.findById(1L)).thenReturn(Optional.of(exam));
        when(resultRepository.findByExamId(1L)).thenReturn(List.of(ExamResult.create(exam, 7L, 6)));

        assertThatThrownBy(() -> service.updateExam(1L, new UpdateExamRequest(null, null, null,
                null, null, Map.of("1", "2"), null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));
        verify(examRepository, never()).save(any());
    }

    @Test
    void zeroPassFailCutoffIsRejected() {
        Exam exam = passFailExam();
        when(examRepository.findById(1L)).thenReturn(Optional.of(exam));
        when(resultRepository.findByExamId(1L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.updateExam(1L, new UpdateExamRequest(null, null, null,
                null, null, null, null, null, 0)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));
        verify(examRepository, never()).save(any());
    }

    @Test
    void passFailCutoffAboveMaximumScoreIsRejected() {
        Exam exam = passFailExam();
        when(examRepository.findById(1L)).thenReturn(Optional.of(exam));
        when(resultRepository.findByExamId(1L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.updateExam(1L, new UpdateExamRequest(null, null, null,
                null, null, null, null, null, 11)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));
        verify(examRepository, never()).save(any());
    }

    private Exam passFailExam() {
        return Exam.createForAssignment("PNP", ExamCategory.PASS_FAIL, GradingType.ABSOLUTE,
                GradeScale.NINE_GRADE, 1, Map.of("1", "1"), Map.of("1", 10),
                Map.of("1", "CHOICE"), 5);
    }

    private Exam gradedExam() {
        return Exam.createForAssignment("Graded", ExamCategory.GRADED, GradingType.ABSOLUTE,
                GradeScale.NINE_GRADE, 1, Map.of("1", "1"), Map.of("1", 100),
                Map.of("1", "CHOICE"), 80);
    }
}
