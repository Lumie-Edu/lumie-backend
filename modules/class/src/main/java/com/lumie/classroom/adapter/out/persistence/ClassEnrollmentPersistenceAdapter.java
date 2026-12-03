package com.lumie.classroom.adapter.out.persistence;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.classroom.application.port.out.ClassEnrollmentPersistencePort;
import com.lumie.classroom.domain.entity.ClassEnrollment;
import com.lumie.classroom.domain.vo.EnrollmentStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ClassEnrollmentPersistenceAdapter implements ClassEnrollmentPersistencePort {
    private final ClassEnrollmentJpaRepository repository;

    @Override public PageResult<ClassEnrollment> findByClassEntityId(Long classId, PageQuery pageable) {
        return SpringPaging.from(repository.findByClassEntityId(classId, SpringPaging.toPageable(pageable)));
    }
    @Override public List<ClassEnrollment> findByStudentId(Long studentId) {
        return repository.findByStudentId(studentId);
    }
    @Override public List<ClassEnrollment> findByStudentIdAndStatus(Long studentId, EnrollmentStatus status) {
        return repository.findByStudentIdAndStatus(studentId, status);
    }
    @Override
    public List<StudentClassLink> findCurrentStudentClassLinks(Collection<Long> studentIds) {
        return repository.findCurrentStudentClassLinks(studentIds);
    }

    @Override public List<ClassEnrollment> findByStudentIdInAndStatus(Collection<Long> studentIds, EnrollmentStatus status) {
        return repository.findByStudentIdInAndStatus(studentIds, status);
    }
    @Override public PageResult<ClassEnrollment> findByStudentId(Long studentId, PageQuery pageable) {
        return SpringPaging.from(repository.findByStudentId(studentId, SpringPaging.toPageable(pageable)));
    }
    @Override public PageResult<ClassEnrollment> findByStudentIdAndStatus(Long studentId, EnrollmentStatus status, PageQuery pageable) {
        return SpringPaging.from(repository.findByStudentIdAndStatus(studentId, status, SpringPaging.toPageable(pageable)));
    }
    @Override public List<ClassEnrollment> findByClassEntityIdAndStatus(Long classId, EnrollmentStatus status) {
        return repository.findByClassEntityIdAndStatus(classId, status);
    }
    @Override
    public List<String> findCurrentClassNamesByStudentId(long studentId, PageQuery pageable) {
        return repository.findCurrentClassNamesByStudentId(studentId, SpringPaging.toPageable(pageable));
    }

    @Override
    public List<EnrollmentStatus> findChatbotMembershipStatuses(long studentId, List<Long> classIds) {
        return repository.findChatbotMembershipStatuses(studentId, classIds);
    }

    @Override
    public List<Long> findCurrentlyEnrolledCandidates(List<Long> candidateStudentIds) {
        return repository.findCurrentlyEnrolledCandidates(candidateStudentIds);
    }

    @Override public List<Long> findStudentIdsByStatus(EnrollmentStatus status) {
        return repository.findStudentIdsByStatus(status);
    }
    @Override
    public long countCurrentStudents(List<Long> classIds) {
        return repository.countCurrentStudents(classIds);
    }

    @Override public List<Long> findCurrentStudentIds(List<Long> classIds,List<Long> visibleStudentIds) {
        if (classIds.isEmpty() || (visibleStudentIds!=null && visibleStudentIds.isEmpty())) return List.of();
        return visibleStudentIds==null ? repository.findCurrentStudentIds(classIds)
                : repository.findVisibleCurrentStudentIds(classIds,visibleStudentIds);
    }
    @Override public long countByClassEntityIdAndStatus(Long classId, EnrollmentStatus status) {
        return repository.countByClassEntityIdAndStatus(classId, status);
    }
    @Override public boolean existsByClassEntityIdAndStudentId(Long classId, Long studentId) {
        return repository.existsByClassEntityIdAndStudentId(classId, studentId);
    }
    @Override public boolean existsByClassEntityIdAndStudentIdAndStatus(Long classId, Long studentId, EnrollmentStatus status) {
        return repository.existsByClassEntityIdAndStudentIdAndStatus(classId, studentId, status);
    }
    @Override public boolean existsByStudentIdAndStatus(Long studentId, EnrollmentStatus status) {
        return repository.existsByStudentIdAndStatus(studentId, status);
    }
    @Override public List<ClassEnrollment> findAllByStudentIdAndStatus(Long studentId, EnrollmentStatus status) {
        return repository.findAllByStudentIdAndStatus(studentId, status);
    }
    @Override public Optional<ClassEnrollment> findByClassEntityIdAndStudentId(Long classId, Long studentId) {
        return repository.findByClassEntityIdAndStudentId(classId, studentId);
    }
    @Override public Optional<ClassEnrollment> findById(Long enrollmentId) { return repository.findById(enrollmentId); }
    @Override public ClassEnrollment save(ClassEnrollment enrollment) { return repository.save(enrollment); }
    @Override public List<ClassEnrollment> saveAll(Iterable<ClassEnrollment> enrollments) {
        return repository.saveAll(enrollments);
    }
    @Override public void delete(ClassEnrollment enrollment) { repository.delete(enrollment); }
}
