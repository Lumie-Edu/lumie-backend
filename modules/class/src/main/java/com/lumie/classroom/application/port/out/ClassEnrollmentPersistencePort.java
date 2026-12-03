package com.lumie.classroom.application.port.out;

import com.lumie.classroom.domain.entity.ClassEnrollment;
import com.lumie.classroom.domain.vo.EnrollmentStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

public interface ClassEnrollmentPersistencePort {
    PageResult<ClassEnrollment> findByClassEntityId(Long classId, PageQuery pageable);
    List<ClassEnrollment> findByStudentId(Long studentId);
    List<ClassEnrollment> findByStudentIdAndStatus(Long studentId, EnrollmentStatus status);
    List<ClassEnrollment> findByStudentIdInAndStatus(Collection<Long> studentIds, EnrollmentStatus status);
    List<StudentClassLink> findCurrentStudentClassLinks(Collection<Long> studentIds);
    record StudentClassLink(Long classId, String className, Long studentId) {}

    PageResult<ClassEnrollment> findByStudentId(Long studentId, PageQuery pageable);
    PageResult<ClassEnrollment> findByStudentIdAndStatus(Long studentId, EnrollmentStatus status, PageQuery pageable);
    List<ClassEnrollment> findByClassEntityIdAndStatus(Long classId, EnrollmentStatus status);
    List<String> findCurrentClassNamesByStudentId(long studentId, PageQuery pageable);
    List<EnrollmentStatus> findChatbotMembershipStatuses(long studentId, List<Long> classIds);
    List<Long> findCurrentlyEnrolledCandidates(List<Long> candidateStudentIds);

    List<Long> findStudentIdsByStatus(EnrollmentStatus status);
    long countCurrentStudents(List<Long> classIds);
    List<Long> findCurrentStudentIds(List<Long> classIds,List<Long> visibleStudentIds);
    long countByClassEntityIdAndStatus(Long classId, EnrollmentStatus status);
    boolean existsByClassEntityIdAndStudentId(Long classId, Long studentId);
    boolean existsByClassEntityIdAndStudentIdAndStatus(Long classId, Long studentId, EnrollmentStatus status);
    boolean existsByStudentIdAndStatus(Long studentId, EnrollmentStatus status);
    List<ClassEnrollment> findAllByStudentIdAndStatus(Long studentId, EnrollmentStatus status);
    Optional<ClassEnrollment> findByClassEntityIdAndStudentId(Long classId, Long studentId);
    Optional<ClassEnrollment> findById(Long enrollmentId);
    ClassEnrollment save(ClassEnrollment enrollment);
    List<ClassEnrollment> saveAll(Iterable<ClassEnrollment> enrollments);
    void delete(ClassEnrollment enrollment);
}
