package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true)
public class SemanticAuthorizationService {
    private static final int MAX_INSTRUCTOR_CLASSES = 1000;
    private final AuthService auth;
    private final StaffService staff;
    private final ClassService classes;
    private final StudentService students;

    public AccessScope current(Long actorId) {
        String slug=TenantContextHolder.getRequiredTenant();
        long tenantId=TenantContextHolder.getRequiredTenantId();
        var actor=activeActor(actorId);
        String role=actor.role();
        if (!"INSTRUCTOR".equals(role)) return new AccessScope(tenantId,actorId,role,List.of(),List.of(),true);
        var assigned = classes.findAssistantAssignedClassIds(actor.staffId(), MAX_INSTRUCTOR_CLASSES + 1);
        boolean complete = assigned.size() <= MAX_INSTRUCTOR_CLASSES;
        var classIds = List.copyOf(assigned.subList(0, Math.min(assigned.size(), MAX_INSTRUCTOR_CLASSES)));
        var studentIds = classIds.isEmpty() ? List.<Long>of()
                : classes.getAssistantCurrentCohort(slug, classIds, null).studentIds();
        var active = studentIds.isEmpty() ? List.<Long>of()
                : students.findActiveAssistantIdentitiesByStudentIds(studentIds).stream()
                        .map(StudentService.ActiveStudentIdentity::studentId).distinct().sorted().toList();
        return new AccessScope(tenantId, actorId, role, classIds, active, complete);
    }
    public AccessScope currentPrincipal(Long actorId) {
        long tenantId=TenantContextHolder.getRequiredTenantId();
        var actor=activeActor(actorId);
        return new AccessScope(tenantId,actorId,actor.role(),List.of(),List.of(),true);
    }

    public void requireActiveActor(Long actorId) {
        TenantContextHolder.getRequiredTenantId();
        activeActor(actorId);
    }
    public boolean isActiveActor(Long actorId) {
        TenantContextHolder.getRequiredTenantId();
        return findActiveActor(actorId).isPresent();
    }

    private record Actor(String role,Long staffId) {}
    private Actor activeActor(Long actorId) {
        return findActiveActor(actorId).orElseThrow(SemanticAuthorizationService::denied);
    }

    private Optional<Actor> findActiveActor(Long actorId) {
        String slug=TenantContextHolder.getRequiredTenant();
        var role=auth.getActiveUserRole(actorId);
        if (role.isEmpty()) return Optional.empty();
        String value=role.orElseThrow();
        if ("OWNER".equals(value)) return Optional.of(new Actor(value,null));
        if (!List.of("MANAGER","INSTRUCTOR").contains(value)) return Optional.empty();
        return staff.findActiveStaffIdByUserId(slug,actorId).map(staffId -> new Actor(value,staffId));
    }
    private static AiException denied() { return new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED); }
}
