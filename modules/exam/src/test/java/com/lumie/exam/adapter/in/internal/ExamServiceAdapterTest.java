package com.lumie.exam.adapter.in.internal;

import com.lumie.exam.api.ExamService;
import com.lumie.exam.application.dto.request.CreateExamRequest;
import com.lumie.exam.application.service.ExamCommandService;
import com.lumie.exam.application.service.ExamQuestionTypeService;
import com.lumie.exam.application.service.GradeCalculator;
import com.lumie.exam.application.service.ResultCommandService;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.ExamResult;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.ExamSource;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import com.lumie.exam.test.ExamFixtures;
import com.lumie.common.tenant.TenantContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("ExamServiceAdapter 단위 테스트")
class ExamServiceAdapterTest {

    @Mock
    private ExamResultPersistencePort examResultRepository;

    @Mock
    private ExamPersistencePort examRepository;

    @Mock
    private ResultCommandService resultCommandService;

    @Mock
    private ExamCommandService examCommandService;

    @Mock
    private ExamQuestionTypeService examQuestionTypeService;

    @Spy
    private GradeCalculator gradeCalculator = new GradeCalculator();

    @InjectMocks
    private ExamServiceAdapter examServiceAdapter;

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
    }

    @Test
    void assignmentOmrDelegatesThroughTenantContext() {
        var values = List.of(new ExamService.OmrQuestionInput(1, "OBJECTIVE", List.of("1", "2"), List.of()));
        var result = List.of(new ExamService.OmrPreviewItem(1, "READ", "2"));
        byte[] photo = {1};
        given(resultCommandService.assignmentOmrInput(10L, 1)).willReturn(values);
        given(resultCommandService.previewAssignmentOmr(10L, 1, photo)).willReturn(result);
        assertThat(examServiceAdapter.assignmentOmrInput("academy-a", 10L, 1)).isEqualTo(values);
        assertThat(examServiceAdapter.previewAssignmentOmr("academy-a", 10L, 1, photo)).isEqualTo(result);
    }

    @Test
    void seedsQuestionTypeDefaultsSynchronouslyWithinTenantContext() {
        examServiceAdapter.seedTenantQuestionTypeDefaults("academy-a", 22L, List.of("KOREAN", "ENGLISH"));

        verify(examQuestionTypeService).seedDefaultQuestionTypesIfEmpty(List.of("KOREAN", "ENGLISH"));
        assertThat(TenantContextHolder.getTenant()).isNull();
    }

    @Test
    void assignmentResultCalculatesAbsoluteGradeForStoredAndUnstoredHistory() {
        Exam exam = ExamFixtures.aGradedExam();
        ExamResult stored = ExamFixtures.anExamResult(exam, 1L, 60);
        stored.assignGrade(7);
        ReflectionTestUtils.setField(stored, "id", 11L);
        ExamResult unknown = ExamFixtures.anExamResult(exam, 2L, 60);
        ReflectionTestUtils.setField(unknown, "id", 12L);
        given(examResultRepository.findByExamId(1L)).willReturn(List.of(stored, unknown));

        Map<Long, ExamService.AssignmentResultData> results = examServiceAdapter.getResultsForAssignment("tenant-a", 1L);

        assertThat(results.get(11L).grade()).isEqualTo(4);
        assertThat(results.get(12L).grade()).isEqualTo(4);
    }

    @Test
    void assignmentRelativeGradeUsesFullExamCohort() {
        Exam exam = Exam.create("상대 시험", ExamCategory.GRADED, GradingType.RELATIVE,
                GradeScale.NINE_GRADE, 1, Map.of("1", "1"), Map.of("1", 100), Map.of("1", "단답"), null);
        ExamResult first = ExamFixtures.anExamResult(exam, 1L, 100, List.of(true));
        ExamResult second = ExamFixtures.anExamResult(exam, 2L, 60, List.of(false));
        ReflectionTestUtils.setField(first, "id", 11L);
        ReflectionTestUtils.setField(second, "id", 12L);
        given(examResultRepository.findByExamId(1L)).willReturn(List.of(first, second));

        Map<Long, ExamService.AssignmentResultData> results = examServiceAdapter.getResultsForAssignment("tenant-a", 1L);

        assertThat(results.get(11L).grade()).isEqualTo(1);
        assertThat(results.get(12L).grade()).isEqualTo(5);
    }

    @Test
    @DisplayName("과제용 시험 생성은 시험 관리에 노출되지 않는 private 생성으로 위임한다")
    void createExamForAssignment_delegatesToCommandService() {
        given(examCommandService.createAssignmentExam(any(CreateExamRequest.class), org.mockito.ArgumentMatchers.eq(42L))).willReturn(99L);

        Long examId = examServiceAdapter.createExamForAssignment("tenant-a", new ExamService.CreateExamData(
                "전용 시험",
                "GRADED",
                "ABSOLUTE",
                "NINE_GRADE",
                2,
                Map.of("1", "2", "2", "3"),
                Map.of("1", 50, "2", 50),
                Map.of("1", "객관식", "2", "객관식"),
                60, 42L
        ));

        assertThat(examId).isEqualTo(99L);
        verify(examCommandService).createAssignmentExam(new CreateExamRequest(
                "전용 시험",
                ExamCategory.GRADED,
                GradingType.ABSOLUTE,
                GradeScale.NINE_GRADE,
                2,
                Map.of("1", "2", "2", "3"),
                Map.of("1", 50, "2", 50),
                Map.of("1", "객관식", "2", "객관식"),
                60
        ), 42L);
    }

    @Test
    void deleteExamForAssignment_deletesOnlyPrivateExam() {
        Exam exam = ExamFixtures.aGradedExam();
        ReflectionTestUtils.setField(exam, "id", 99L);
        ReflectionTestUtils.setField(exam, "source", ExamSource.ASSIGNMENT);
        given(examRepository.findById(99L)).willReturn(Optional.of(exam));

        examServiceAdapter.deleteExamForAssignment("tenant-a", 99L);

        verify(examCommandService).deleteExam(99L);
    }

    @Test
    void deleteExamForAssignment_rejectsManagedExam() {
        given(examRepository.findById(99L)).willReturn(Optional.of(ExamFixtures.aGradedExam()));

        assertThatThrownBy(() -> examServiceAdapter.deleteExamForAssignment("tenant-a", 99L))
                .isInstanceOf(com.lumie.common.exception.BusinessException.class);
        verifyNoInteractions(examCommandService);
    }

    @Test
    void deleteExamForAssignment_rejectsMissingExamId() {
        assertThatThrownBy(() -> examServiceAdapter.deleteExamForAssignment("tenant-a", null))
                .isInstanceOf(com.lumie.common.exception.BusinessException.class);
        verifyNoInteractions(examRepository, examCommandService);
    }

    @Test
    @DisplayName("과제용 시험 조회는 정답 없이 문항 메타데이터만 반환한다")
    void getExamForAssignment_returnsSafeMetadata() {
        given(examRepository.findById(1L)).willReturn(Optional.of(ExamFixtures.aGradedExam()));

        Optional<ExamService.ExamAssignmentData> result = examServiceAdapter.getExamForAssignment("tenant-a", 1L);

        assertThat(result).isPresent();
        ExamService.ExamAssignmentData exam = result.orElseThrow();
        assertThat(exam.name()).isEqualTo("테스트 시험");
        assertThat(exam.totalPossibleScore()).isEqualTo(100);
        assertThat(exam.questions()).hasSize(5);
        assertThat(exam.questions().get(0).questionNumber()).isEqualTo(1);
        assertThat(exam.questions().get(0).score()).isEqualTo(20);
        assertThat(exam.questions().get(0).questionType()).isEqualTo("단답");
    }

    @Test
    void passFailAssignmentExamHasNoAcademicGradingSettings() {
        Exam exam = Exam.create("PNP", ExamCategory.PASS_FAIL, GradingType.RELATIVE,
                GradeScale.FIVE_GRADE, 1, Map.of("1", "1"), Map.of("1", 10), Map.of("1", "단답"), 6);
        given(examRepository.findById(1L)).willReturn(Optional.of(exam));

        ExamService.ExamAssignmentData data = examServiceAdapter.getExamForAssignment("tenant-a", 1L).orElseThrow();

        assertThat(data.gradingType()).isNull();
        assertThat(data.gradeScale()).isNull();
        assertThat(data.passScore()).isEqualTo(6);
    }

    @Test
    @DisplayName("수동 채점은 command service 결과를 그대로 전달한다")
    void gradeManualAnswers_delegatesToCommandService() {
        ExamService.ManualGradeResult expected = new ExamService.ManualGradeResult(
                10L,
                1L,
                100L,
                80,
                100,
                2,
                null,
                List.of(new ExamService.QuestionGradeData(11L, 1, "1", true, 20, 20, "1", "단답"))
        );
        given(resultCommandService.gradeManualAnswers(1L, 100L, Map.of("1", "1"))).willReturn(expected);

        ExamService.ManualGradeResult result = examServiceAdapter.gradeManualAnswers(
                "tenant-a",
                1L,
                100L,
                Map.of("1", "1")
        );

        verify(resultCommandService).gradeManualAnswers(1L, 100L, Map.of("1", "1"));
        assertThat(result).isEqualTo(expected);
    }

}
