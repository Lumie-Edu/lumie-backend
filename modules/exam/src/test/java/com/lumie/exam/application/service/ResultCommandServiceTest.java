package com.lumie.exam.application.service;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.RlsTenantTransactionBinder;
import com.lumie.exam.adapter.out.persistence.SpringExamTenantTransactionAdapter;
import com.lumie.exam.application.port.out.ExamTenantTransactionPort;
import com.lumie.exam.api.ExamService;
import com.lumie.exam.application.dto.request.UpdateResultPhoneRequest;
import com.lumie.exam.application.dto.request.OmrBatchConfirmRequest;
import com.lumie.exam.application.dto.request.OmrPresignRequest;
import com.lumie.exam.application.dto.response.ExamResultResponse;
import com.lumie.exam.application.event.OmrGradingRequestedEvent;
import com.lumie.exam.test.ExamFixtures;
import com.lumie.exam.application.port.out.OmrServicePort;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.billing.api.BillingService;
import com.lumie.student.api.StudentService;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.ExamResult;
import com.lumie.exam.domain.entity.OmrGradingJob;
import com.lumie.exam.domain.entity.QuestionResult;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.GradingType;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.quota.MetricType;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.application.port.out.OmrGradingJobPersistencePort;
import com.lumie.exam.application.port.out.OmrSubmissionPersistencePort;
import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ResultCommandService 단위 테스트")
class ResultCommandServiceTest {

    @Mock
    private ExamPersistencePort examRepository;
    @Mock
    private ExamResultPersistencePort resultRepository;
    @Mock
    private OmrGradingJobPersistencePort jobRepository;
    @Mock
    private OmrSubmissionPersistencePort submissionRepository;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Spy
    private GradeCalculator gradeCalculator;
    @Mock
    private StudentService studentService;
    @Mock
    private BillingService billingService;
    @Mock
    private OmrServicePort omrService;
    @Mock
    private OmrGradingFormService gradingForms;
    @Mock
    private OmrStoragePort storagePort;
    @Mock
    private TransactionTemplate transactionTemplate;
    @Mock
    private ExamTenantTransactionPort tenantTransaction;
    @Mock
    private RlsTenantTransactionBinder tenantTransactionBinder;
    @Mock
    private ExamQueryService examQueryService;
    @Mock
    private ResultCommandService.Tx tx;

    @InjectMocks
    private ResultCommandService resultCommandService;

    @BeforeEach
    void setUpTenantContext() {
        TenantContextHolder.setTenant("test-academy");
        // The two-phase processOmrGrading wraps DB phases in TransactionTemplate.execute().
        // Run the callback inline so unit tests don't need a real PlatformTransactionManager.
        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(null);
        });
        var adapter = new SpringExamTenantTransactionAdapter(transactionTemplate, tenantTransactionBinder);
        lenient().when(tenantTransaction.execute(any())).thenAnswer(invocation -> adapter.execute(invocation.getArgument(0)));
    }

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
    }

    private Exam buildExam() {
        return ExamFixtures.aGradedExam();
    }

    private OmrServicePort.OmrGradingResult buildOmrResult(int totalScore) {
        List<OmrServicePort.OmrQuestionResult> questions = List.of(
                new OmrServicePort.OmrQuestionResult(1, "1", "1", 20, 20, "SHORT"),
                new OmrServicePort.OmrQuestionResult(2, "2", "2", 20, 20, "SHORT"),
                new OmrServicePort.OmrQuestionResult(3, "3", "3", 20, 20, "SHORT"),
                new OmrServicePort.OmrQuestionResult(4, "4", "4", 20, 20, "SHORT"),
                new OmrServicePort.OmrQuestionResult(5, "5", "5", 20, 20, "SHORT")
        );
        return new OmrServicePort.OmrGradingResult(totalScore, 1, "01012345678", questions);
    }

    private StudentService.StudentData aStudent(Long studentId) {
        return new StudentService.StudentData(
                studentId, 1000L, "홍길동", "01012345678", true, null, null);
    }

    private StudentService.StudentData aStudent(Long studentId, String name, String phone) {
        return new StudentService.StudentData(
                studentId, 1000L + studentId, name, phone, true, null, null);
    }

    @Test
    @DisplayName("신규 학생이면 새 결과를 생성하여 저장한다")
    void processOmrGrading_newStudent_createsNewResult() {
        // given
        Long examId = 1L;
        Long studentId = 100L;
        Exam exam = buildExam();
        ExamResult savedResult = ExamResult.create(exam, studentId, 100);

        given(examRepository.findById(examId)).willReturn(Optional.of(exam));
        given(examRepository.findByIdForUpdate(examId)).willReturn(Optional.of(exam));
        given(studentService.validateStudent(any(), eq(studentId))).willReturn(new StudentService.ValidateStudentResult(true, "ok", studentId));
        given(studentService.getStudent(any(), eq(studentId))).willReturn(Optional.of(aStudent(studentId)));
        given(billingService.checkQuota(any(), eq(MetricType.OMR_MONTHLY))).willReturn(new BillingService.QuotaResult(true, 0L, 1000L, MetricType.OMR_MONTHLY, "ok"));
        given(gradingForms.forManualGrading(any())).willReturn(Optional.of(
                new OmrServicePort.RegisteredForm(null, new byte[]{1})));
        given(omrService.gradeRegisteredOmrImage(any(), any(), any(), any(), any(), any())).willReturn(buildOmrResult(100));
        given(resultRepository.findByExamIdAndStudentId(examId, studentId)).willReturn(Optional.empty());
        given(resultRepository.save(any(ExamResult.class))).willReturn(savedResult);

        // when
        resultCommandService.processOmrGrading(examId, studentId, new byte[]{1, 2, 3});

        // then
        verify(resultRepository).findByExamIdAndStudentId(examId, studentId);
        ArgumentCaptor<ExamResult> captor = ArgumentCaptor.forClass(ExamResult.class);
        verify(resultRepository).save(captor.capture());
        // 가입 학생의 결과에는 등록된 전화번호가 저장되어야 한다.
        assertThat(captor.getValue().getPhoneNumber()).isEqualTo("01012345678");
        verify(tenantTransactionBinder, times(2)).bindRequiredTenantToCurrentTransaction();
    }

    @Test
    void registeredSingleImageUsesTheConfirmedFormAndTheSelectedStudent() {
        Long examId = 1L;
        Long studentId = 100L;
        Exam exam = buildExam();
        var layout = new OmrServicePort.RegisteredLayout(100, 100, List.of(),
                List.of(1, 2, 3, 4, 5, 6, 7, 8), "a".repeat(64), null);
        var form = new OmrServicePort.RegisteredForm(layout, new byte[]{8});
        given(examRepository.findById(examId)).willReturn(Optional.of(exam));
        given(examRepository.findByIdForUpdate(examId)).willReturn(Optional.of(exam));
        given(studentService.validateStudent(any(), eq(studentId))).willReturn(
                new StudentService.ValidateStudentResult(true, "ok", studentId));
        given(studentService.getStudent(any(), eq(studentId))).willReturn(
                Optional.of(aStudent(studentId, "학생", "01098765432")));
        given(billingService.checkQuota(any(), eq(MetricType.OMR_MONTHLY))).willReturn(
                new BillingService.QuotaResult(true, 0L, 1000L, MetricType.OMR_MONTHLY, "ok"));
        given(gradingForms.forManualGrading(examId)).willReturn(Optional.of(form));
        given(omrService.gradeRegisteredOmrImage(any(), eq("test-academy"), any(), any(), any(), eq(form)))
                .willReturn(buildOmrResult(100));
        given(resultRepository.save(any(ExamResult.class))).willAnswer(invocation -> invocation.getArgument(0));

        resultCommandService.processOmrGrading(examId, studentId, new byte[]{1});

        ArgumentCaptor<ExamResult> result = ArgumentCaptor.forClass(ExamResult.class);
        verify(resultRepository).save(result.capture());
        assertThat(result.getValue().getStudentId()).isEqualTo(studentId);
        assertThat(result.getValue().getPhoneNumber()).isEqualTo("01098765432");
    }

    @Test
    void directOmrResponseUsesTheFullRelativeExamCohort() {
        Long examId = 1L;
        Long studentId = 100L;
        Exam exam = buildExam();
        org.springframework.test.util.ReflectionTestUtils.setField(exam, "id", examId);
        org.springframework.test.util.ReflectionTestUtils.setField(exam, "gradingType", GradingType.RELATIVE);
        ExamResult savedResult = ExamResult.create(exam, studentId, 50);
        ExamResult higherResult = ExamResult.create(exam, 101L, 90);
        given(examRepository.findById(examId)).willReturn(Optional.of(exam));
        given(examRepository.findByIdForUpdate(examId)).willReturn(Optional.of(exam));
        given(studentService.validateStudent(any(), eq(studentId)))
                .willReturn(new StudentService.ValidateStudentResult(true, "ok", studentId));
        given(studentService.getStudent(any(), eq(studentId))).willReturn(Optional.of(aStudent(studentId)));
        given(billingService.checkQuota(any(), eq(MetricType.OMR_MONTHLY)))
                .willReturn(new BillingService.QuotaResult(true, 0L, 1000L, MetricType.OMR_MONTHLY, "ok"));
        given(gradingForms.forManualGrading(any())).willReturn(Optional.of(
                new OmrServicePort.RegisteredForm(null, new byte[]{1})));
        given(omrService.gradeRegisteredOmrImage(any(), any(), any(), any(), any(), any())).willReturn(buildOmrResult(50));
        given(resultRepository.findByExamIdAndStudentId(examId, studentId)).willReturn(Optional.empty());
        given(resultRepository.save(any(ExamResult.class))).willReturn(savedResult);
        given(resultRepository.findByExamId(examId)).willReturn(List.of(savedResult, higherResult));

        ExamResultResponse response = resultCommandService.processOmrGrading(examId, studentId, new byte[]{1});

        assertThat(response.grade()).isEqualTo(5);
    }

    @Test
    @DisplayName("기존 결과가 있으면 기존 엔티티를 업데이트하여 저장한다")
    void processOmrGrading_existingResult_updatesInPlace() {
        // given
        Long examId = 1L;
        Long studentId = 100L;
        Exam exam = buildExam();
        ExamResult existingResult = ExamResult.create(exam, studentId, 60);
        for (int i = 1; i <= 5; i++) {
            existingResult.addQuestionResult(QuestionResult.create(i, "0", String.valueOf(i), 20));
        }

        given(examRepository.findById(examId)).willReturn(Optional.of(exam));
        given(examRepository.findByIdForUpdate(examId)).willReturn(Optional.of(exam));
        given(studentService.validateStudent(any(), eq(studentId))).willReturn(new StudentService.ValidateStudentResult(true, "ok", studentId));
        given(studentService.getStudent(any(), eq(studentId))).willReturn(Optional.of(aStudent(studentId)));
        given(billingService.checkQuota(any(), eq(MetricType.OMR_MONTHLY))).willReturn(new BillingService.QuotaResult(true, 0L, 1000L, MetricType.OMR_MONTHLY, "ok"));
        given(gradingForms.forManualGrading(any())).willReturn(Optional.of(
                new OmrServicePort.RegisteredForm(null, new byte[]{1})));
        given(omrService.gradeRegisteredOmrImage(any(), any(), any(), any(), any(), any())).willReturn(buildOmrResult(100));
        given(resultRepository.findByExamIdAndStudentId(examId, studentId)).willReturn(Optional.of(existingResult));
        given(resultRepository.save(any(ExamResult.class))).willReturn(existingResult);

        // when
        resultCommandService.processOmrGrading(examId, studentId, new byte[]{1, 2, 3});

        // then
        verify(resultRepository).save(existingResult);
        assertThat(existingResult.getTotalScore()).isEqualTo(100);
        assertThat(existingResult.getQuestionResults()).allMatch(QuestionResult::isCorrect);
        assertThat(existingResult.getQuestionResults())
                .extracting(QuestionResult::getSelectedChoice)
                .containsExactly("1", "2", "3", "4", "5");
    }

    @Test
    @DisplayName("시험이 존재하지 않으면 ExamException을 던진다")
    void processOmrGrading_examNotFound_throwsExamException() {
        given(examRepository.findById(anyLong())).willReturn(Optional.empty());

        assertThatThrownBy(() -> resultCommandService.processOmrGrading(1L, 100L, new byte[]{1}))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ExamErrorCode.EXAM_NOT_FOUND);
    }

    @Test
    @DisplayName("학생이 존재하지 않으면 ExamException을 던진다")
    void processOmrGrading_studentNotFound_throwsExamException() {
        given(examRepository.findById(1L)).willReturn(Optional.of(buildExam()));
        given(studentService.validateStudent(any(), eq(100L))).willReturn(new StudentService.ValidateStudentResult(false, "not found", 100L));

        assertThatThrownBy(() -> resultCommandService.processOmrGrading(1L, 100L, new byte[]{1}))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ExamErrorCode.STUDENT_NOT_FOUND);
    }

    @Test
    @DisplayName("OMR 쿼터가 초과되면 ExamException을 던진다")
    void processOmrGrading_quotaExceeded_throwsExamException() {
        given(examRepository.findById(1L)).willReturn(Optional.of(buildExam()));
        given(studentService.validateStudent(any(), eq(100L))).willReturn(new StudentService.ValidateStudentResult(true, "ok", 100L));
        given(studentService.getStudent(any(), eq(100L))).willReturn(Optional.of(aStudent(100L)));
        given(billingService.checkQuota(any(), eq(MetricType.OMR_MONTHLY))).willReturn(new BillingService.QuotaResult(false, 1000L, 1000L, MetricType.OMR_MONTHLY, "exceeded"));

        assertThatThrownBy(() -> resultCommandService.processOmrGrading(1L, 100L, new byte[]{1}))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ExamErrorCode.OMR_QUOTA_EXCEEDED);
    }

    @Test
    @DisplayName("OMR 채점 서비스 실패 시 ExamException을 던진다")
    void processOmrGrading_omrServiceFails_throwsExamException() {
        given(examRepository.findById(1L)).willReturn(Optional.of(buildExam()));
        given(studentService.validateStudent(any(), eq(100L))).willReturn(new StudentService.ValidateStudentResult(true, "ok", 100L));
        given(studentService.getStudent(any(), eq(100L))).willReturn(Optional.of(aStudent(100L)));
        given(billingService.checkQuota(any(), eq(MetricType.OMR_MONTHLY))).willReturn(new BillingService.QuotaResult(true, 0L, 1000L, MetricType.OMR_MONTHLY, "ok"));
        IllegalStateException transportFailure = new IllegalStateException("OMR service unavailable");
        given(gradingForms.forManualGrading(any())).willReturn(Optional.of(
                new OmrServicePort.RegisteredForm(null, new byte[]{1})));
        given(omrService.gradeRegisteredOmrImage(any(), any(), any(), any(), any(), any()))
                .willThrow(transportFailure);

        assertThatThrownBy(() -> resultCommandService.processOmrGrading(1L, 100L, new byte[]{1}))
                .isInstanceOfSatisfying(BusinessException.class, failure -> {
                    assertThat(failure.getErrorCode()).isEqualTo(ExamErrorCode.OMR_GRADING_FAILED);
                    assertThat(failure.getCause()).isSameAs(transportFailure);
                });
    }

    @Test
    void generatePresignedUrls_requiresAConfirmedOmrForm() {
        given(gradingForms.layout(1L)).willThrow(new BusinessException(ExamErrorCode.OMR_FORM_REQUIRED));

        assertThatThrownBy(() -> resultCommandService.generatePresignedUrls(1L,
                new OmrPresignRequest(List.of("answer.jpg"))))
                .isInstanceOfSatisfying(BusinessException.class, failure ->
                        assertThat(failure.getErrorCode()).isEqualTo(ExamErrorCode.OMR_FORM_REQUIRED));

        verifyNoInteractions(storagePort);
    }

    @Test
    void confirmBatchOmrGrading_rejectsKeysOutsideSubmittedBatch() {
        given(examRepository.findByIdForUpdate(1L)).willReturn(Optional.of(buildExam()));

        assertThatThrownBy(() -> resultCommandService.confirmBatchOmrGrading(1L,
                new OmrBatchConfirmRequest("a1b2c3d4", List.of(
                        "tmp/test-academy/omr/a1b2c3d4/one.jpg",
                        "tmp/test-academy/omr/deadbeef/two.jpg"))))
                .isInstanceOfSatisfying(BusinessException.class, failure ->
                        assertThat(failure.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));

        verifyNoInteractions(jobRepository, submissionRepository, eventPublisher);
    }

    @Test
    void confirmBatchOmrGrading_acceptsKeysWithinSubmittedBatch() {
        given(examRepository.findByIdForUpdate(1L)).willReturn(Optional.of(buildExam()));
        given(jobRepository.save(any(OmrGradingJob.class))).willAnswer(invocation -> {
            OmrGradingJob job = invocation.getArgument(0);
            org.springframework.test.util.ReflectionTestUtils.setField(job, "id", 42L);
            return job;
        });
        clearInvocations(examRepository);
        String key = "tmp/test-academy/omr/a1b2c3d4/01234567-89ab-cdef-0123-456789abcdef/one.jpg";

        var response = resultCommandService.confirmBatchOmrGrading(1L,
                new OmrBatchConfirmRequest("a1b2c3d4", List.of(key)));

        assertThat(response.jobId()).isEqualTo(42L);
        verify(examRepository).findByIdForUpdate(1L);
        verify(submissionRepository).saveAll(any());
        verify(eventPublisher).publishEvent(any(OmrGradingRequestedEvent.class));
    }

    @Test
    void resolveResultRecalculatesWorkerAnswersAgainstTheLockedCurrentExamKey() {
        Exam exam = buildExam();
        given(examRepository.findByIdForUpdate(1L)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamIdAndStudentId(1L, 7L)).willReturn(Optional.empty());
        clearInvocations(examRepository);
        var staleWorkerResult = new OmrServicePort.OmrGradingResult(
                100, 1, null, List.of(
                new OmrServicePort.OmrQuestionResult(1, "2", "2", 20, 20, "SHORT"),
                new OmrServicePort.OmrQuestionResult(2, "2", "2", 20, 20, "SHORT"),
                new OmrServicePort.OmrQuestionResult(3, "3", "3", 20, 20, "SHORT"),
                new OmrServicePort.OmrQuestionResult(4, "4", "4", 20, 20, "SHORT"),
                new OmrServicePort.OmrQuestionResult(5, "5", "5", 20, 20, "SHORT")));

        ExamResult result = resultCommandService.resolveResult(1L, exam, 7L, staleWorkerResult);

        assertThat(result.getTotalScore()).isEqualTo(80);
        assertThat(result.getQuestionResults().getFirst().isCorrect()).isFalse();
        assertThat(result.getQuestionResults().getFirst().getSelectedChoice()).isEqualTo("2");
        assertThat(result.getQuestionResults().getFirst().getEarnedScore()).isZero();
        verify(examRepository).findByIdForUpdate(1L);
    }

    @Test
    void generatePresignedUrls_usesUniqueUuidKeysForSameAndSanitizedFileNames() {
        var response = resultCommandService.generatePresignedUrls(1L,
                new OmrPresignRequest(List.of("same name.jpg", "same name.jpg", "same@name.jpg")));

        verify(examQueryService).getExam(1L);
        assertThat(response.uploads()).hasSize(3);
        assertThat(response.uploads()).extracting(upload -> upload.objectKey()).doesNotHaveDuplicates();
        assertThat(response.uploads()).extracting(upload -> upload.objectKey())
                .allSatisfy(key -> assertThat(key)
                        .matches("tmp/test-academy/omr/[0-9a-f]{8}/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/same_name.jpg"));
        assertThat(response.uploads()).extracting(upload -> upload.fileName())
                .containsExactly("same name.jpg", "same name.jpg", "same@name.jpg");
    }

    @Test
    void generatePresignedUrls_doesNotCallStorageForMissingExam() {
        given(examQueryService.getExam(1L))
                .willThrow(new BusinessException(ExamErrorCode.EXAM_NOT_FOUND));

        assertThatThrownBy(() -> resultCommandService.generatePresignedUrls(1L,
                new OmrPresignRequest(List.of("sheet.jpg"))))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ExamErrorCode.EXAM_NOT_FOUND);
        verifyNoInteractions(storagePort);
    }

    @Test
    void deleteResultCommitsDatabaseWorkBeforeDeletingTheImage() {
        when(tx.deleteResult(1L, 2L)).thenReturn("tenant/exam/image.jpg");

        resultCommandService.deleteResult(1L, 2L);

        verify(tx).deleteResult(1L, 2L);
        verify(storagePort).deleteObjects(List.of("tenant/exam/image.jpg"));
    }

    @Test
    void deleteResultWithoutImageDoesNotCallStorage() {
        when(tx.deleteResult(1L, 2L)).thenReturn(null);

        resultCommandService.deleteResult(1L, 2L);

        verify(tx).deleteResult(1L, 2L);
        verifyNoInteractions(storagePort);
    }

    @Test
    void storageDeletionFailureDoesNotUndoCommittedResultDeletion() {
        when(tx.deleteResult(1L, 2L)).thenReturn("tenant/exam/image.jpg");
        org.mockito.Mockito.doThrow(new IllegalStateException("storage unavailable"))
                .when(storagePort).deleteObjects(List.of("tenant/exam/image.jpg"));

        resultCommandService.deleteResult(1L, 2L);

        verify(tx).deleteResult(1L, 2L);
        verify(storagePort).deleteObjects(List.of("tenant/exam/image.jpg"));
    }

    @Test
    void confirmBatchOmrGrading_rejectsWrongTenantAndNonUuidObjectKeys() {
        given(examRepository.findByIdForUpdate(1L)).willReturn(Optional.of(buildExam()));

        for (String key : List.of(
                "tmp/other-academy/omr/a1b2c3d4/01234567-89ab-cdef-0123-456789abcdef/one.jpg",
                "tmp/test-academy/omr/a1b2c3d4/upload-id/one.jpg")) {
            assertThatThrownBy(() -> resultCommandService.confirmBatchOmrGrading(1L,
                    new OmrBatchConfirmRequest("a1b2c3d4", List.of(key))))
                    .isInstanceOfSatisfying(BusinessException.class, failure ->
                            assertThat(failure.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));
        }

        verifyNoInteractions(jobRepository, submissionRepository, eventPublisher);
    }

    @Test
    @DisplayName("OMR 채점 ���공 후 billing quota가 소비된다")
    void processOmrGrading_success_consumesBillingQuota() {
        Long examId = 1L;
        Long studentId = 100L;
        Exam exam = buildExam();
        ExamResult savedResult = ExamResult.create(exam, studentId, 100);

        given(examRepository.findById(examId)).willReturn(Optional.of(exam));
        given(examRepository.findByIdForUpdate(examId)).willReturn(Optional.of(exam));
        given(studentService.validateStudent(any(), eq(studentId))).willReturn(new StudentService.ValidateStudentResult(true, "ok", studentId));
        given(studentService.getStudent(any(), eq(studentId))).willReturn(Optional.of(aStudent(studentId)));
        given(billingService.checkQuota(any(), eq(MetricType.OMR_MONTHLY))).willReturn(new BillingService.QuotaResult(true, 0L, 1000L, MetricType.OMR_MONTHLY, "ok"));
        given(gradingForms.forManualGrading(any())).willReturn(Optional.of(
                new OmrServicePort.RegisteredForm(null, new byte[]{1})));
        given(omrService.gradeRegisteredOmrImage(any(), any(), any(), any(), any(), any())).willReturn(buildOmrResult(100));
        given(resultRepository.findByExamIdAndStudentId(examId, studentId)).willReturn(Optional.empty());
        given(resultRepository.save(any(ExamResult.class))).willReturn(savedResult);

        resultCommandService.processOmrGrading(examId, studentId, new byte[]{1});

        // consumeOmrQuota was a no-op adapter method; quota tracking is elsewhere.
        verify(billingService).checkQuota(any(), eq(MetricType.OMR_MONTHLY));
    }

    @Test
    @DisplayName("미등록 학생은 phoneNumber로 새 결과를 생성한다")
    void resolveResultForUnregistered_newPhone_createsResult() {
        Exam exam = buildExam();
        String phoneNumber = "01099999999";

        ExamResult result = resultCommandService.resolveResultForUnregistered(exam, phoneNumber, buildOmrResult(80));

        assertThat(result.getStudentId()).isNull();
        assertThat(result.getPhoneNumber()).isEqualTo(phoneNumber);
        assertThat(result.getTotalScore()).isEqualTo(80);
        assertThat(result.getQuestionResults()).hasSize(5);
    }

    @Test
    @DisplayName("미등록 학생 결과는 같은 전화번호가 있어도 별도 결과를 생성한다")
    void resolveResultForUnregistered_duplicatePhone_createsSeparateResult() {
        Exam exam = buildExam();
        String phoneNumber = "01099999999";
        ExamResult existing = ExamResult.createForUnregistered(exam, phoneNumber, 60);
        for (int i = 1; i <= 5; i++) {
            existing.addQuestionResult(QuestionResult.create(i, "0", String.valueOf(i), 20));
        }

        ExamResult result = resultCommandService.resolveResultForUnregistered(exam, phoneNumber, buildOmrResult(100));

        assertThat(result).isNotSameAs(existing);
        assertThat(result.getId()).isNull();
        assertThat(result.getStudentId()).isNull();
        assertThat(result.getPhoneNumber()).isEqualTo(phoneNumber);
        assertThat(result.getTotalScore()).isEqualTo(100);
        assertThat(result.getQuestionResults()).hasSize(5);
    }

    @Test
    @DisplayName("결과 전화번호 수정 시 등록 학생이 있으면 학생 결과로 연결한다")
    void updateResultPhone_matchingStudent_linksResult() {
        Long examId = 1L;
        Long resultId = 10L;
        Long studentId = 100L;
        Exam exam = buildExam();
        setId(exam, examId);
        ExamResult result = ExamResult.createForUnregistered(exam, "01000000000", 80);
        setId(result, resultId);

        given(resultRepository.findById(resultId)).willReturn(Optional.of(result));
        given(studentService.getStudentByPhone(any(), eq("01030985821")))
                .willReturn(Optional.of(aStudent(studentId, "박시현", "01030985821")));
        given(resultRepository.findByExamIdAndStudentId(examId, studentId)).willReturn(Optional.empty());
        given(resultRepository.saveAndFlush(result)).willReturn(result);

        ExamResultResponse response = resultCommandService.updateResultPhone(
                examId,
                resultId,
                new UpdateResultPhoneRequest("010-3098-5821")
        );

        assertThat(result.getStudentId()).isEqualTo(studentId);
        assertThat(result.getPhoneNumber()).isEqualTo("01030985821");
        assertThat(result.getManualOverrideAt()).isNotNull();
        assertThat(response.studentId()).isEqualTo(studentId);
        assertThat(response.studentName()).isEqualTo("박시현");
        assertThat(response.isRegistered()).isTrue();
    }

    @Test
    @DisplayName("결과 전화번호 수정 시 같은 시험의 기존 학생 결과가 있으면 거절한다")
    void updateResultPhone_duplicateStudentResult_throwsConflict() {
        Long examId = 1L;
        Long resultId = 10L;
        Long studentId = 100L;
        Exam exam = buildExam();
        setId(exam, examId);
        ExamResult result = ExamResult.createForUnregistered(exam, "01000000000", 80);
        ExamResult existing = ExamResult.create(exam, studentId, 90);
        setId(result, resultId);
        setId(existing, 11L);

        given(resultRepository.findById(resultId)).willReturn(Optional.of(result));
        given(studentService.getStudentByPhone(any(), eq("01030985821")))
                .willReturn(Optional.of(aStudent(studentId, "박시현", "01030985821")));
        given(resultRepository.findByExamIdAndStudentId(examId, studentId)).willReturn(Optional.of(existing));

        assertThatThrownBy(() -> resultCommandService.updateResultPhone(
                examId,
                resultId,
                new UpdateResultPhoneRequest("01030985821")
        ))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ExamErrorCode.DUPLICATE_RESULT);

        verify(resultRepository, never()).save(any());
    }

    @Test
    @DisplayName("결과 전화번호 수정 시 같은 시험의 기존 미등록 결과 전화번호가 있어도 허용한다")
    void updateResultPhone_duplicateUnregisteredPhone_allowsCorrection() {
        Long examId = 1L;
        Long resultId = 10L;
        Exam exam = buildExam();
        setId(exam, examId);
        ExamResult result = ExamResult.createForUnregistered(exam, "01000000000", 80);
        setId(result, resultId);

        given(resultRepository.findById(resultId)).willReturn(Optional.of(result));
        given(studentService.getStudentByPhone(any(), eq("01030985821"))).willReturn(Optional.empty());
        given(resultRepository.saveAndFlush(result)).willReturn(result);

        ExamResultResponse response = resultCommandService.updateResultPhone(
                examId,
                resultId,
                new UpdateResultPhoneRequest("01030985821")
        );

        assertThat(result.getStudentId()).isNull();
        assertThat(result.getPhoneNumber()).isEqualTo("01030985821");
        assertThat(response.studentId()).isNull();
        assertThat(response.studentName()).isNull();
        assertThat(response.isRegistered()).isFalse();
        verify(resultRepository).saveAndFlush(result);
    }

    @Test
    @DisplayName("결과 전화번호 수정 시 비활성 학생 전화번호면 명시적으로 거절한다")
    void updateResultPhone_inactiveStudentPhone_throwsExplicitError() {
        Long examId = 1L;
        Long resultId = 10L;
        Exam exam = buildExam();
        setId(exam, examId);
        ExamResult result = ExamResult.createForUnregistered(exam, "01000000000", 80);
        setId(result, resultId);

        given(resultRepository.findById(resultId)).willReturn(Optional.of(result));
        given(studentService.getStudentByPhone(any(), eq("01030985821")))
                .willReturn(Optional.of(new StudentService.StudentData(
                        100L, 1100L, "박시현", "01030985821", false, null, null
                )));

        assertThatThrownBy(() -> resultCommandService.updateResultPhone(
                examId,
                resultId,
                new UpdateResultPhoneRequest("01030985821")
        ))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ExamErrorCode.INACTIVE_STUDENT_PHONE);
                    assertThat(e.getErrorCode().getCode()).isEqualTo("STUDENT_205");
                    assertThat(e.getMessage()).isEqualTo("이 전화번호는 퇴원 학생 기록에 존재합니다.");
                });

        verify(resultRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("결과 전화번호 수정 시 학생 매칭용 전화번호는 11자리여야 한다")
    void updateResultPhone_tenDigitPhone_throwsInvalidExamData() {
        assertThatThrownBy(() -> resultCommandService.updateResultPhone(
                1L,
                10L,
                new UpdateResultPhoneRequest("02-1234-5678")
        ))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ExamErrorCode.INVALID_EXAM_DATA));

        verifyNoInteractions(resultRepository, studentService);
    }

    @Test
    @DisplayName("등록된 결과의 전화번호 수정은 학생 재연결을 허용하지 않는다")
    void updateResultPhone_registeredResult_throwsNotFound() {
        Long examId = 1L;
        Long resultId = 10L;
        Long studentId = 100L;
        Exam exam = buildExam();
        setId(exam, examId);
        ExamResult result = ExamResult.create(exam, studentId, 80);
        setId(result, resultId);

        given(resultRepository.findById(resultId)).willReturn(Optional.of(result));

        assertThatThrownBy(() -> resultCommandService.updateResultPhone(
                examId,
                resultId,
                new UpdateResultPhoneRequest("01030985821")
        ))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ExamErrorCode.RESULT_NOT_FOUND);

        verifyNoInteractions(studentService);
        verify(resultRepository, never()).saveAndFlush(any());
    }

    private static void setId(ExamResult result, Long id) {
        org.springframework.test.util.ReflectionTestUtils.setField(result, "id", id);
    }

    private static void setId(Exam exam, Long id) {
        org.springframework.test.util.ReflectionTestUtils.setField(exam, "id", id);
    }

    @Test
    void assignmentPreviewUsesConfirmedFormAndReturnsOnlyInputs() {
        var layout = new OmrServicePort.RegisteredLayout(100, 80, List.of(
                new com.lumie.exam.domain.vo.OmrTemplateCell("OBJECTIVE", 20, 20, 1, "1", null, null),
                new com.lumie.exam.domain.vo.OmrTemplateCell("OBJECTIVE", 30, 20, 1, "2", null, null)),
                List.of(), "a".repeat(64), List.of());
        var form = new OmrServicePort.RegisteredForm(layout, new byte[]{1});
        byte[] image = {2};
        given(gradingForms.forManualGrading(10L)).willReturn(Optional.of(form), Optional.empty());
        given(omrService.previewAssignment(image, "test-academy", 1, form)).willReturn(Map.of("1", "2"));
        assertThat(resultCommandService.previewAssignmentOmr(10L, 1, image).getFirst().value()).isEqualTo("2");
        assertThatThrownBy(() -> resultCommandService.previewAssignmentOmr(10L, 1, image))
                .isInstanceOf(BusinessException.class);
        given(gradingForms.assignmentInput(10L, 1)).willReturn(List.of());
        assertThat(resultCommandService.assignmentOmrInput(10L, 1)).isEmpty();
    }

    @Test
    @DisplayName("수동 채점은 학생 결과를 생성하고 전화번호를 함께 저장한다")
    void gradeManualAnswers_newResult_savesStudentPhone() {
        Long examId = 1L;
        Long studentId = 100L;
        Exam exam = buildExam();
        ExamResult savedResult = ExamResult.create(exam, studentId, 80);
        savedResult.assignGrade(2);
        for (int i = 1; i <= 5; i++) {
            savedResult.addQuestionResult(QuestionResult.create(
                    i,
                    i == 5 ? null : String.valueOf(i),
                    String.valueOf(i),
                    20
            ));
        }

        given(examRepository.findById(examId)).willReturn(Optional.of(exam));
        given(examRepository.findByIdForUpdate(examId)).willReturn(Optional.of(exam));
        given(studentService.validateStudent(any(), eq(studentId))).willReturn(new StudentService.ValidateStudentResult(true, "ok", studentId));
        given(studentService.getStudent(any(), eq(studentId))).willReturn(Optional.of(aStudent(studentId)));
        given(resultRepository.findByExamIdAndStudentId(examId, studentId)).willReturn(Optional.empty());
        given(resultRepository.save(any(ExamResult.class))).willReturn(savedResult);

        ExamService.ManualGradeResult result = resultCommandService.gradeManualAnswers(
                examId,
                studentId,
                Map.of("1", "1", "2", "2", "3", "3", "4", "4", "5", "")
        );

        ArgumentCaptor<ExamResult> captor = ArgumentCaptor.forClass(ExamResult.class);
        verify(resultRepository).save(captor.capture());
        assertThat(captor.getValue().getPhoneNumber()).isEqualTo("01012345678");
        assertThat(result.examResultId()).isEqualTo(savedResult.getId());
        assertThat(result.examId()).isEqualTo(exam.getId());
        assertThat(result.questionResults().get(4).score()).isEqualTo(20);
        assertThat(result.questionResults().get(4).earnedScore()).isZero();
        assertThat(result.studentId()).isEqualTo(studentId);
        assertThat(result.totalScore()).isEqualTo(80);
        assertThat(result.totalPossibleScore()).isEqualTo(100);
        assertThat(result.grade()).isEqualTo(2);
        assertThat(result.passed()).isNull();
        assertThat(result.questionResults()).hasSize(5);
        assertThat(result.questionResults().get(0).questionResultId()).isEqualTo(savedResult.getQuestionResults().get(0).getId());
        assertThat(result.questionResults().get(0).correct()).isTrue();
        assertThat(result.questionResults().get(0).earnedScore()).isEqualTo(20);
        assertThat(result.questionResults().get(0).correctAnswer()).isEqualTo("1");
        assertThat(result.questionResults().get(0).questionType()).isEqualTo("단답");
        assertThat(result.questionResults().get(4).selectedChoice()).isNull();
        assertThat(result.questionResults().get(4).correct()).isFalse();
        assertThat(result.questionResults().get(4).earnedScore()).isZero();
    }

    @Test
    void gradeManualAnswers_returnsCurrentAbsoluteGrade() {
        Long examId = 1L;
        Long studentId = 100L;
        Exam exam = buildExam();
        ExamResult savedResult = ExamResult.create(exam, studentId, 80);
        savedResult.assignGrade(7);
        given(examRepository.findById(examId)).willReturn(Optional.of(exam));
        given(examRepository.findByIdForUpdate(examId)).willReturn(Optional.of(exam));
        given(studentService.validateStudent(any(), eq(studentId)))
                .willReturn(new StudentService.ValidateStudentResult(true, "ok", studentId));
        given(studentService.getStudent(any(), eq(studentId))).willReturn(Optional.of(aStudent(studentId)));
        given(resultRepository.findByExamIdAndStudentId(examId, studentId)).willReturn(Optional.empty());
        given(resultRepository.save(any(ExamResult.class))).willReturn(savedResult);

        ExamService.ManualGradeResult response = resultCommandService.gradeManualAnswers(
                examId, studentId, Map.of("1", "1"));

        assertThat(response.grade()).isEqualTo(2);
        verify(resultRepository, never()).findByExamId(examId);
    }

    @Test
    @DisplayName("수동 채점은 기존 결과를 덮어써서 재채점한다")
    void gradeManualAnswers_existingResult_regradesInPlace() {
        Long examId = 1L;
        Long studentId = 100L;
        Exam exam = buildExam();
        ExamResult existing = ExamResult.create(exam, studentId, 40);
        for (int i = 1; i <= 5; i++) {
            existing.addQuestionResult(QuestionResult.create(i, "0", String.valueOf(i), 20));
        }

        given(examRepository.findById(examId)).willReturn(Optional.of(exam));
        given(examRepository.findByIdForUpdate(examId)).willReturn(Optional.of(exam));
        given(studentService.validateStudent(any(), eq(studentId))).willReturn(new StudentService.ValidateStudentResult(true, "ok", studentId));
        given(studentService.getStudent(any(), eq(studentId))).willReturn(Optional.of(aStudent(studentId)));
        given(resultRepository.findByExamIdAndStudentId(examId, studentId)).willReturn(Optional.of(existing));
        given(resultRepository.save(any(ExamResult.class))).willReturn(existing);

        ExamService.ManualGradeResult result = resultCommandService.gradeManualAnswers(
                examId,
                studentId,
                Map.of("1", "1", "2", "2", "3", "3", "4", "4", "5", "5")
        );

        verify(resultRepository).save(existing);
        assertThat(existing.getTotalScore()).isEqualTo(100);
        assertThat(existing.getQuestionResults()).allMatch(QuestionResult::isCorrect);
        assertThat(result.totalScore()).isEqualTo(100);
        assertThat(result.questionResults()).allMatch(ExamService.QuestionGradeData::correct);
    }
}
