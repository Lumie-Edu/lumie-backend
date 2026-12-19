package com.lumie.assignment.application.service;

import com.lumie.assignment.application.dto.response.ExamAssignmentResponse;
import com.lumie.assignment.application.dto.response.StudentAssignmentDetailResponse;
import com.lumie.assignment.application.dto.response.SubmissionResponse;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssignmentOmrPreviewServiceTest {
    private final AssignmentQueryService assignments = mock(AssignmentQueryService.class);
    private final ExamService exams = mock(ExamService.class);
    private final AssignmentOmrPreviewService service = new AssignmentOmrPreviewService(assignments, exams);
    private final byte[] photo = {1, 2};

    @Test
    void resolvesExamAndQuestionCountFromTheEligibleStudentsAssignment() {
        var question = new ExamService.OmrQuestionInput(1, "OBJECTIVE", List.of("1", "2"), List.of());
        var exam = new ExamAssignmentResponse(93L, "영어", "GRADED", null, null, 1, 2, null, List.of(question));
        when(assignments.getCurrentStudentAssignment(7L))
                .thenReturn(new StudentAssignmentDetailResponse(null, true, null, exam, List.of()));
        var answers = List.of(new ExamService.OmrPreviewItem(1, "READ", "1"));
        when(exams.previewAssignmentOmr("test", 93L, 1, photo)).thenReturn(answers);
        TenantContextHolder.withinContext("test", 1L, () -> {
            assertThat(service.preview(7L, photo)).isEqualTo(answers);
        });
    }

    @Test
    void closedAlreadySubmittedAndManualAssignmentsNeverReachWorker() {
        var exam = new ExamAssignmentResponse(93L, "영어", "GRADED", null, null, 1, 2, null, List.of());
        when(assignments.getCurrentStudentAssignment(7L))
                .thenReturn(new StudentAssignmentDetailResponse(null, false, null, exam, List.of()))
                .thenReturn(new StudentAssignmentDetailResponse(null, true, mock(SubmissionResponse.class), exam, List.of()))
                .thenReturn(new StudentAssignmentDetailResponse(null, true, null, exam, List.of()));
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.preview(7L, photo)).isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(exams);
    }

    @Test
    void assignmentWithoutLinkedExamCannotBePreviewed() {
        when(assignments.getCurrentStudentAssignment(7L))
                .thenReturn(new StudentAssignmentDetailResponse(null, true, null, null, List.of()));
        assertThatThrownBy(() -> service.preview(7L, photo)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(exams);
    }
}
