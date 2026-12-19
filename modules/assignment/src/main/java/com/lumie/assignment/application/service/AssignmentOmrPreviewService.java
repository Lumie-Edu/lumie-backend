package com.lumie.assignment.application.service;

import com.lumie.assignment.domain.exception.AssignmentErrorCode;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AssignmentOmrPreviewService {
    private final AssignmentQueryService assignments;
    private final ExamService exams;

    public List<ExamService.OmrPreviewItem> preview(Long id, byte[] image) {
        var detail = assignments.getCurrentStudentAssignment(id);
        if (!detail.canSubmit()) throw new BusinessException(AssignmentErrorCode.ASSIGNMENT_CLOSED);
        if (detail.submission() != null) throw new BusinessException(AssignmentErrorCode.DUPLICATE_SUBMISSION);
        var exam = detail.exam();
        if (exam == null || exam.omrInput().isEmpty()) {
            throw new BusinessException(AssignmentErrorCode.INVALID_SUBMISSION);
        }
        return exams.previewAssignmentOmr(TenantContextHolder.getRequiredTenant(), exam.id(), exam.totalQuestions(), image);
    }
}
