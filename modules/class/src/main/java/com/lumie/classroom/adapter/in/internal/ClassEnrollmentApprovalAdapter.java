package com.lumie.classroom.adapter.in.internal;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.classroom.api.ClassEnrollmentApprovalService;
import com.lumie.classroom.application.port.out.ClassEnrollmentPersistencePort;
import com.lumie.classroom.application.port.out.ClassPersistencePort;
import com.lumie.classroom.application.service.ClassCommandService;
import com.lumie.common.tenant.TenantContextHolder;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class ClassEnrollmentApprovalAdapter implements ClassEnrollmentApprovalService {
    private final ClassPersistencePort classes;
    private final ClassEnrollmentPersistencePort enrollments;
    private final ClassCommandService commands;

    @Override
    @Transactional(readOnly = true)
    public List<ClassTarget> findExactClassTargets(String name) {
        TenantContextHolder.getRequiredTenantId();
        return classes.findExactEnrollmentTargets(name, SpringPaging.from(PageRequest.ofSize(2)));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasEnrollment(long classId, long studentId) {
        TenantContextHolder.getRequiredTenantId();
        return enrollments.existsByClassEntityIdAndStudentId(classId, studentId);
    }

    @Override
    public boolean enrollConfirmed(ClassTarget target, long studentId) {
        TenantContextHolder.getRequiredTenantId();
        return commands.enrollConfirmed(target, studentId);
    }
}
