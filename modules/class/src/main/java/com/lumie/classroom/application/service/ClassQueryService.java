package com.lumie.classroom.application.service;

import com.lumie.common.auth.CurrentStudentResolver;
import com.lumie.classroom.application.dto.ClassEnrollmentResponse;
import com.lumie.classroom.application.dto.ClassResponse;
import com.lumie.classroom.domain.entity.ClassEnrollment;
import com.lumie.classroom.domain.entity.ClassEntity;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.staff.api.StaffService;
import com.lumie.classroom.domain.exception.ClassErrorCode;
import com.lumie.common.exception.BusinessException;
import com.lumie.classroom.application.port.out.ClassEnrollmentPersistencePort;
import com.lumie.classroom.application.port.out.ClassPersistencePort;
import com.lumie.classroom.domain.vo.ClassSearchCriteria;
import com.lumie.classroom.domain.vo.EnrollmentStatus;
import com.lumie.student.api.StudentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;


@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ClassQueryService {

    private static final String DELETED_TEACHER_NAME = "삭제된 강사";

    private final ClassPersistencePort classRepository;
    private final ClassEnrollmentPersistencePort enrollmentRepository;
    private final StaffService staffService;
    private final StudentService studentService;

    public ClassResponse getClass(Long id) {
        ClassEntity entity = classRepository.findById(id)
            .orElseThrow(() -> new BusinessException(ClassErrorCode.CLASS_NOT_FOUND,
                "Class not found with id: %d".formatted(id)));

        String teacherName = resolveTeacherName(entity);
        return ClassResponse.from(entity, teacherName);
    }

    public Page<ClassResponse> listClasses(Long teacherId, String search, Pageable pageable) {
        ClassSearchCriteria criteria = new ClassSearchCriteria(teacherId, search);

        Page<ClassEntity> page = classRepository.findAll(criteria, pageable);
        Map<Long, String> teacherNames = resolveTeacherNames(page.getContent());

        return page.map(entity ->
            ClassResponse.from(entity, resolveTeacherName(entity, teacherNames))
        );
    }

    public List<com.lumie.classroom.api.ClassService.AssistantClassName> assistantClassNames(List<Long> classIds) {
        return classIds.isEmpty() ? List.of() : classRepository.assistantClassNames(classIds);
    }

    public List<Long> findAssistantAssignedClassIds(long teacherId, int limit) {
        if (teacherId < 1 || limit < 1 || limit > 1001) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        }
        return classRepository.findAssistantAssignedClassIds(teacherId, PageRequest.ofSize(limit));
    }

    public List<Long> findCurrentTeacherIdsByExactClassName(String name) {
        if (name == null || name.isBlank() || name.length() > 200) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        }
        return classRepository.findCurrentTeacherIdsByExactClassName(name.strip(), PageRequest.ofSize(2));
    }

    public Page<ClassPersistencePort.AssistantClassRow> findExactAssistantClasses(String name,List<Long> allowedClassIds,Pageable pageable) {
        if (name==null || name.isBlank() || name.length()>200 || (allowedClassIds!=null && allowedClassIds.size()>1000)) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        }
        if (allowedClassIds!=null && allowedClassIds.isEmpty()) return Page.empty(pageable);
        return classRepository.findExactName(name.strip(), allowedClassIds, pageable);
    }

    public Optional<ClassPersistencePort.AssistantClassRow> getAssistantClass(Long id) {
        return classRepository.findAssistantClassById(id);
    }

    public long countAssistantCurrentStudents(List<Long> classIds) {
        if (classIds == null || classIds.size() > 1000) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        }
        return classIds.isEmpty() ? 0 : enrollmentRepository.countCurrentStudents(classIds);
    }

    public List<com.lumie.classroom.api.ClassService.AssignedClass> findAssistantClassesByTeacherId(
            long teacherId, Pageable pageable) {
        return classRepository.findAssistantClassesByTeacherId(teacherId, pageable);
    }

    public Page<ClassResponse> getClassesByTeacher(Long teacherId, Pageable pageable) {
        Page<ClassEntity> page = classRepository.findByTeacherId(teacherId, pageable);
        String teacherName = resolveTeacherName(teacherId);

        return page.map(entity ->
            ClassResponse.from(entity, teacherName)
        );
    }

    public Page<ClassResponse> getClassesByStudent(Long studentId, Pageable pageable) {
        Page<ClassEntity> page = classRepository.findEnrolledClassesByStudentIdAndStatus(
            studentId,
            EnrollmentStatus.ENROLLED,
            pageable
        );
        Map<Long, String> teacherNames = resolveTeacherNames(page.getContent());

        return page.map(entity ->
            ClassResponse.from(entity, resolveTeacherName(entity, teacherNames))
        );
    }

    public Page<ClassResponse> getClassesForCurrentStudent(Pageable pageable) {
        return getClassesByStudent(currentStudentId(), pageable);
    }

    private String resolveTeacherName(ClassEntity entity) {
        return resolveTeacherName(entity, Map.of());
    }

    private String resolveTeacherName(ClassEntity entity, Map<Long, String> knownNames) {
        Long teacherId = entity.getTeacherId();
        if (teacherId == null) {
            return entity.isTeacherDeleted() ? DELETED_TEACHER_NAME : null;
        }
        if (knownNames.containsKey(teacherId)) {
            return knownNames.get(teacherId);
        }
        String slug = TenantContextHolder.getRequiredTenant();
        return staffService.getStaff(slug, teacherId)
            .map(StaffService.StaffData::name)
            .orElse(DELETED_TEACHER_NAME);
    }

    private String resolveTeacherName(Long teacherId) {
        if (teacherId == null) {
            return null;
        }
        String slug = TenantContextHolder.getRequiredTenant();
        return staffService.getStaff(slug, teacherId)
            .map(StaffService.StaffData::name)
            .orElse(DELETED_TEACHER_NAME);
    }

    private Map<Long, String> resolveTeacherNames(List<ClassEntity> classes) {
        Map<Long, String> names = new HashMap<>();
        classes.stream()
            .map(ClassEntity::getTeacherId)
            .filter(Objects::nonNull)
            .distinct()
            .forEach(id -> names.put(id, resolveTeacherName(id)));
        return names;
    }

    public List<Long> getEnrolledStudentIds(Long classId) {
        return enrollmentRepository.findByClassEntityIdAndStatus(classId, EnrollmentStatus.ENROLLED)
            .stream()
            .map(ClassEnrollment::getStudentId)
            .filter(Objects::nonNull)
            .toList();
    }

    public List<Long> getAssistantCurrentCohort(List<Long> classIds,List<Long> visibleStudentIds) {
        if (classIds==null || classIds.size()>1000) throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        if (classIds.isEmpty() || (visibleStudentIds!=null && visibleStudentIds.isEmpty())) return List.of();
        return enrollmentRepository.findCurrentStudentIds(classIds.stream().distinct().sorted().toList(),
                visibleStudentIds==null?null:visibleStudentIds.stream().distinct().sorted().toList()).stream().distinct().sorted().toList();
    }

    public List<Long> findCurrentlyEnrolledCandidates(List<Long> candidateStudentIds) {
        if (candidateStudentIds.size() > 1000) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        }
        return candidateStudentIds.isEmpty() ? List.of() : enrollmentRepository.findCurrentlyEnrolledCandidates(candidateStudentIds);
    }

    public List<Long> getActiveEnrolledStudentIds() {
        return enrollmentRepository.findStudentIdsByStatus(EnrollmentStatus.ENROLLED);
    }

    public com.lumie.classroom.api.ClassService.MembershipState assistantMembershipState(long studentId, List<Long> classIds) {
        var statuses = classIds.isEmpty() ? List.<EnrollmentStatus>of()
                : enrollmentRepository.findAssistantMembershipStatuses(studentId, classIds);
        if (statuses.contains(EnrollmentStatus.ENROLLED)) {
            return com.lumie.classroom.api.ClassService.MembershipState.CURRENT;
        }
        return statuses.contains(EnrollmentStatus.DROPPED)
                ? com.lumie.classroom.api.ClassService.MembershipState.WITHDRAWN
                : com.lumie.classroom.api.ClassService.MembershipState.NO_CURRENT_MEMBERSHIP;
    }

    public List<String> findCurrentClassNamesByStudentId(long studentId, int limit) {
        if (studentId < 1 || limit < 1 || limit > 51) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        }
        return enrollmentRepository.findCurrentClassNamesByStudentId(studentId, PageRequest.ofSize(limit));
    }

    public List<StudentClassRow> getEnrolledClassesForStudents(Collection<Long> studentIds) {
        if (studentIds == null || studentIds.isEmpty()) {
            return List.of();
        }
        return enrollmentRepository.findCurrentStudentClassLinks(studentIds).stream()
                .map(row -> new StudentClassRow(row.classId(), row.className(), row.studentId()))
                .toList();
    }

    public boolean isStudentEnrolledInClass(Long studentId, Long classId) {
        return enrollmentRepository.existsByClassEntityIdAndStudentIdAndStatus(
            classId,
            studentId,
            EnrollmentStatus.ENROLLED
        );
    }

    public boolean hasActiveEnrollment(Long studentId) {
        return enrollmentRepository.existsByStudentIdAndStatus(studentId, EnrollmentStatus.ENROLLED);
    }

    public boolean hasAssignedClasses(Long staffId) {
        return classRepository.existsByTeacherId(staffId);
    }

    public record StudentClassRow(Long classId, String className, Long studentId) {}

    public Page<ClassEnrollmentResponse> getEnrollments(Long classId, Pageable pageable) {
        return enrollmentRepository.findByClassEntityId(classId, pageable)
            .map(ClassEnrollmentResponse::from);
    }

    private Long currentStudentId() {
        return CurrentStudentResolver.requireStudentId(studentService, CommonErrorCode.RESOURCE_NOT_FOUND);
    }
}
