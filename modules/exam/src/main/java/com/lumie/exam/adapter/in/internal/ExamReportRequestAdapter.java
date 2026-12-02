package com.lumie.exam.adapter.in.internal;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamReportRequestService;
import com.lumie.exam.application.port.out.ExamAssistantDetailsPort;
import com.lumie.exam.application.service.ReportJobService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class ExamReportRequestAdapter implements ExamReportRequestService {
    private final ExamAssistantDetailsPort results;
    private final ReportJobService reports;

    @Override
    @Transactional(readOnly = true)
    public List<Long> reportStudentIds(long examId, int limit) {
        TenantContextHolder.getRequiredTenantId();
        return results.reportStudentIds(examId, limit);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long queueReport(long examId, List<Long> studentIds) {
        TenantContextHolder.getRequiredTenantId();
        return reports.createBatchJob(examId, studentIds);
    }
}
