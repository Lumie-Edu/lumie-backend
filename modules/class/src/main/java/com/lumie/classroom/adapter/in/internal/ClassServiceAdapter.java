package com.lumie.classroom.adapter.in.internal;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.classroom.application.dto.ClassResponse;
import com.lumie.classroom.application.service.ClassCommandService;
import com.lumie.classroom.application.service.ClassQueryService;
import com.lumie.classroom.domain.exception.ClassErrorCode;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.classroom.api.ClassService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.lumie.common.paging.PageResult;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class ClassServiceAdapter implements ClassService {

    private final ClassQueryService classQueryService;
    private final ClassCommandService classCommandService;

    @Override
    public Optional<ClassData> getClass(String tenantSlug, Long classId) {
        return TenantContextHolder.withinContext(tenantSlug, () -> {
            try {
                ClassResponse response = classQueryService.getClass(classId);
                return Optional.of(toClassData(response, TenantContextHolder.getTenantId()));
            } catch (BusinessException e) {
                if (e.getErrorCode() != ClassErrorCode.CLASS_NOT_FOUND) throw e;
                return Optional.<ClassData>empty();
            }
        });
    }

    @Override
    public List<ChatbotClassName> chatbotClassNames(List<Long> classIds) {
        TenantContextHolder.getRequiredTenantId();
        return classQueryService.chatbotClassNames(classIds);
    }

    @Override
    public List<Long> findChatbotAssignedClassIds(long teacherId, int limit) {
        TenantContextHolder.getRequiredTenantId();
        return classQueryService.findChatbotAssignedClassIds(teacherId, limit);
    }

    @Override
    public List<Long> findCurrentTeacherIdsByExactClassName(String name) {
        TenantContextHolder.getRequiredTenantId();
        return classQueryService.findCurrentTeacherIdsByExactClassName(name);
    }

    @Override
    public List<AssignedClass> findChatbotClassesByTeacherId(long teacherId, int limit) {
        TenantContextHolder.getRequiredTenantId();
        if (teacherId < 1 || limit < 1 || limit > 201) {
            throw new com.lumie.common.exception.BusinessException(com.lumie.common.exception.CommonErrorCode.INVALID_INPUT);
        }
        return classQueryService.findChatbotClassesByTeacherId(teacherId, SpringPaging.from(PageRequest.of(0, limit)));
    }

    @Override
    public ClassListData getClassesByTeacher(String tenantSlug, Long teacherId, int page, int size) {
        return TenantContextHolder.withinContext(tenantSlug, () -> {
            PageResult<ClassResponse> classes = classQueryService.getClassesByTeacher(teacherId,
                    SpringPaging.from(PageRequest.of(page, size, Sort.by("id"))));
            Long tenantId = TenantContextHolder.getTenantId();
            return new ClassListData(
                    classes.items().stream().map(r -> toClassData(r, tenantId)).toList(),
                    classes.total(), page, size
            );
        });
    }

    @Override
    public ClassListData getClassesByStudent(String tenantSlug, Long studentId, int page, int size) {
        return TenantContextHolder.withinContext(tenantSlug, () -> {
            PageResult<ClassResponse> classes = classQueryService.getClassesByStudent(studentId,
                    SpringPaging.from(PageRequest.of(page, size)));
            Long tenantId = TenantContextHolder.getTenantId();
            return new ClassListData(
                    classes.items().stream().map(r -> toClassData(r, tenantId)).toList(),
                    classes.total(), page, size
            );
        });
    }

    @Override
    public ClassListData getAllClasses(String tenantSlug, int page, int size) {
        return TenantContextHolder.withinContext(tenantSlug, () -> {
            PageResult<ClassResponse> classes = classQueryService.listClasses(null, null,
                    SpringPaging.from(PageRequest.of(page, size)));
            Long tenantId = TenantContextHolder.getTenantId();
            return new ClassListData(
                    classes.items().stream().map(r -> toClassData(r, tenantId)).toList(),
                    classes.total(), page, size
            );
        });
    }

    @Override
    public ChatbotClassMatches findExactChatbotClasses(String tenantSlug,String name,List<Long> allowedClassIds) {
        return TenantContextHolder.withinContext(tenantSlug,() -> {
            var found=classQueryService.findExactChatbotClasses(name,allowedClassIds,
                    SpringPaging.from(PageRequest.of(0,21,org.springframework.data.domain.Sort.by("id"))));
            return new ChatbotClassMatches(found.items().stream().map(row -> new ChatbotClassMatch(
                    row.id(),row.name(),null,row.createdAt()==null?null:row.createdAt().toString())).toList(),found.total());
        });
    }

    @Override
    public Optional<ClassData> getChatbotClass(String tenantSlug, Long classId) {
        return TenantContextHolder.withinContext(tenantSlug, () ->
                classQueryService.getChatbotClass(classId).map(row -> new ClassData(
                        row.id(), row.name(), TenantContextHolder.getTenantId(), null,
                        row.createdAt() == null ? null : row.createdAt().toString(), null)));
    }

    @Override
    public long countChatbotCurrentStudents(String tenantSlug, List<Long> classIds) {
        return TenantContextHolder.withinContext(tenantSlug,
                () -> classQueryService.countChatbotCurrentStudents(classIds));
    }

    @Override
    public CurrentStudentCohort getChatbotCurrentCohort(String tenantSlug,List<Long> classIds,List<Long> visibleStudentIds) {
        return TenantContextHolder.withinContext(tenantSlug,() -> {
            var ids=classQueryService.getChatbotCurrentCohort(classIds,visibleStudentIds);
            return new CurrentStudentCohort(ids,ids.size());
        });
    }

    @Override
    public List<Long> getEnrolledStudentIds(String tenantSlug, Long classId) {
        return TenantContextHolder.withinContext(tenantSlug, () ->
                classQueryService.getEnrolledStudentIds(classId)
        );
    }

    @Override
    public List<Long> getEnrolledStudentIds(String tenantSlug, Long tenantId, Long classId) {
        return TenantContextHolder.withinContext(tenantSlug, tenantId, () ->
                classQueryService.getEnrolledStudentIds(classId)
        );
    }

    @Override
    public List<Long> findCurrentlyEnrolledCandidates(List<Long> candidateStudentIds) {
        return classQueryService.findCurrentlyEnrolledCandidates(candidateStudentIds);
    }

    @Override
    public List<Long> getActiveEnrolledStudentIds(String tenantSlug, Long tenantId) {
        return TenantContextHolder.withinContext(tenantSlug, tenantId,
                classQueryService::getActiveEnrolledStudentIds);
    }

    @Override
    public MembershipState chatbotMembershipState(long studentId, List<Long> classIds) {
        TenantContextHolder.getRequiredTenantId();
        return classQueryService.chatbotMembershipState(studentId, classIds);
    }

    @Override
    public List<String> findCurrentClassNamesByStudentId(long studentId, int limit) {
        TenantContextHolder.getRequiredTenantId();
        return classQueryService.findCurrentClassNamesByStudentId(studentId, limit);
    }

    @Override
    public List<EnrolledClassData> getEnrolledClassesForStudents(String tenantSlug, Collection<Long> studentIds) {
        return TenantContextHolder.withinContext(tenantSlug, () ->
                classQueryService.getEnrolledClassesForStudents(studentIds).stream()
                        .map(row -> new EnrolledClassData(row.classId(), row.className(), row.studentId()))
                        .toList()
        );
    }

    @Override
    public boolean isStudentEnrolledInClass(String tenantSlug, Long studentId, Long classId) {
        return TenantContextHolder.withinContext(tenantSlug, () ->
                classQueryService.isStudentEnrolledInClass(studentId, classId)
        );
    }

    @Override
    public boolean hasActiveEnrollment(String tenantSlug, Long studentId) {
        return TenantContextHolder.withinContext(tenantSlug, () ->
                classQueryService.hasActiveEnrollment(studentId)
        );
    }

    @Override
    public void dropActiveEnrollmentsForStudent(String tenantSlug, Long studentId) {
        TenantContextHolder.withinContext(tenantSlug, null,
                () -> classCommandService.dropActiveEnrollmentsForStudent(studentId));
    }

    @Override
    public void replaceStudentEnrollments(String tenantSlug, Long studentId, Collection<Long> classIds) {
        TenantContextHolder.withinContext(tenantSlug, null,
                () -> classCommandService.replaceStudentEnrollments(studentId, classIds));
    }

    @Override
    public boolean hasAssignedClasses(String tenantSlug, Long staffId) {
        return TenantContextHolder.withinContext(tenantSlug, () ->
                classQueryService.hasAssignedClasses(staffId)
        );
    }

    private ClassData toClassData(ClassResponse response, Long tenantId) {
        return new ClassData(
                response.id(),
                response.name(),
                tenantId,
                response.teacherId(),
                response.createdAt() != null ? response.createdAt().toString() : "",
                response.updatedAt() != null ? response.updatedAt().toString() : ""
        );
    }
}
