package com.lumie.exam.application.service;

import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.auth.AuthorizationGuard;
import com.lumie.common.auth.Role;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.domain.entity.ReportGenerationJob;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ReportBatchAccess {
    private static final int MAX_INSTRUCTOR_CLASSES = 1000;

    private final AuthService auth;
    private final StaffService staff;
    private final ClassService classes;
    private final StudentService students;
    private final ExamResultPersistencePort results;

    void requireCreation(Long examId, List<Long> studentIds) {
        requireStudents(studentIds);
        var targets = studentIds.stream().distinct().toList();
        if (!new HashSet<>(results.findReportStudentIds(examId, targets)).containsAll(targets)) {
            throw new BusinessException(ExamErrorCode.RESULT_NOT_FOUND);
        }
    }

    void requireJob(Long examId, ReportGenerationJob job) {
        if (!Objects.equals(examId, job.getExam().getId())) {
            throw new BusinessException(ExamErrorCode.RESULT_NOT_FOUND);
        }
        var studentIds = job.getStudentIds();
        if (studentIds == null || !Objects.equals(job.getTotalReports(), studentIds.size())) {
            throw new BusinessException(ExamErrorCode.RESULT_NOT_FOUND);
        }
        requireStudents(studentIds);
    }

    private void requireStudents(List<Long> studentIds) {
        AuthorizationGuard.requireStaff();
        Long actorId = UserContextHolder.getRequiredUserId();
        Role role = UserContextHolder.getUserRole();
        String tenantSlug = TenantContextHolder.getRequiredTenant();
        if (studentIds == null || studentIds.isEmpty() || studentIds.stream().anyMatch(Objects::isNull)
                || auth.getActiveUserRole(actorId).filter(role.name()::equals).isEmpty()) {
            throw denied();
        }

        var targets = studentIds.stream().distinct().toList();
        if (role == Role.OWNER || role == Role.MANAGER) {
            if (role == Role.MANAGER && staff.findActiveStaffIdByUserId(tenantSlug, actorId).isEmpty()) {
                throw denied();
            }
            var registered = students.findAccountLinksByStudentIds(targets).stream()
                    .map(StudentService.StudentAccountLink::studentId).collect(Collectors.toSet());
            if (!registered.containsAll(targets)) throw denied();
            return;
        }

        long staffId = staff.findActiveStaffIdByUserId(tenantSlug, actorId).orElseThrow(ReportBatchAccess::denied);
        var assigned = classes.findAssistantAssignedClassIds(staffId, MAX_INSTRUCTOR_CLASSES + 1);
        if (assigned.isEmpty() || assigned.size() > MAX_INSTRUCTOR_CLASSES
                || !new HashSet<>(classes.getAssistantCurrentCohort(tenantSlug, assigned, targets).studentIds())
                        .containsAll(targets)) {
            throw denied();
        }
        var active = students.findActiveAssistantIdentitiesByStudentIds(targets).stream()
                .map(StudentService.ActiveStudentIdentity::studentId).collect(Collectors.toSet());
        if (!active.containsAll(targets)) throw denied();
    }

    private static BusinessException denied() {
        return new BusinessException(CommonErrorCode.FORBIDDEN);
    }
}
