package com.lumie.classroom.adapter.out.persistence;

import com.lumie.classroom.domain.entity.ClassEnrollment;
import com.lumie.classroom.domain.vo.EnrollmentStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClassEnrollmentJpaRepository extends JpaRepository<ClassEnrollment, Long> {
    Page<ClassEnrollment> findByClassEntityId(Long classEntityId, Pageable pageable);
    List<ClassEnrollment> findByStudentId(Long studentId);
    List<ClassEnrollment> findByStudentIdAndStatus(Long studentId, EnrollmentStatus status);

    @EntityGraph(attributePaths = "classEntity")
    List<ClassEnrollment> findByStudentIdInAndStatus(Collection<Long> studentIds, EnrollmentStatus status);

    Page<ClassEnrollment> findByStudentId(Long studentId, Pageable pageable);
    Page<ClassEnrollment> findByStudentIdAndStatus(Long studentId, EnrollmentStatus status, Pageable pageable);
    List<ClassEnrollment> findByClassEntityIdAndStatus(Long classEntityId, EnrollmentStatus status);

    @Query("SELECT DISTINCT enrollment.studentId FROM ClassEnrollment enrollment "
            + "WHERE enrollment.status = :status AND enrollment.studentId IS NOT NULL")
    List<Long> findStudentIdsByStatus(@Param("status") EnrollmentStatus status);

    String CURRENT_ENROLLMENT = "e.status = com.lumie.classroom.domain.vo.EnrollmentStatus.ENROLLED AND e.droppedAt IS NULL";
    String CURRENT_ENROLLMENTS = " FROM ClassEnrollment e WHERE e.classEntity.id IN :classIds AND "
            + CURRENT_ENROLLMENT + " AND e.studentId IS NOT NULL ";

    @Query("SELECT DISTINCT e.studentId FROM ClassEnrollment e WHERE e.studentId IN :candidateIds AND " + CURRENT_ENROLLMENT)
    List<Long> findCurrentlyEnrolledCandidates(@Param("candidateIds") List<Long> candidateStudentIds);
    @Query("SELECT c.name FROM ClassEnrollment e JOIN e.classEntity c WHERE e.studentId = :studentId AND "
            + CURRENT_ENROLLMENT + " ORDER BY c.name, c.id")
    List<String> findCurrentClassNamesByStudentId(@Param("studentId") long studentId, Pageable pageable);

    @Query("""
            SELECT DISTINCT e.status FROM ClassEnrollment e
            WHERE e.classEntity.id IN :classIds AND e.studentId = :studentId
              AND (e.status <> com.lumie.classroom.domain.vo.EnrollmentStatus.ENROLLED OR e.droppedAt IS NULL)
            """)
    List<EnrollmentStatus> findAssistantMembershipStatuses(
            @Param("studentId") long studentId, @Param("classIds") List<Long> classIds);

    @Query("""
            SELECT new com.lumie.classroom.application.port.out.ClassEnrollmentPersistencePort$StudentClassLink
                  (c.id, c.name, e.studentId)
            FROM ClassEnrollment e JOIN e.classEntity c
            WHERE e.studentId IN :studentIds
              AND e.status = com.lumie.classroom.domain.vo.EnrollmentStatus.ENROLLED
            """)
    List<com.lumie.classroom.application.port.out.ClassEnrollmentPersistencePort.StudentClassLink> findCurrentStudentClassLinks(
            @Param("studentIds") Collection<Long> studentIds);

    String CURRENT_COHORT = "SELECT DISTINCT e.studentId" + CURRENT_ENROLLMENTS;

    @Query("SELECT COUNT(DISTINCT e.studentId)" + CURRENT_ENROLLMENTS)
    long countCurrentStudents(@Param("classIds") List<Long> classIds);
    @Query(CURRENT_COHORT + "ORDER BY e.studentId")
    List<Long> findCurrentStudentIds(@Param("classIds") List<Long> classIds);
    @Query(CURRENT_COHORT + "AND e.studentId IN :visibleIds ORDER BY e.studentId")
    List<Long> findVisibleCurrentStudentIds(@Param("classIds") List<Long> classIds,@Param("visibleIds") List<Long> visibleIds);

    long countByClassEntityIdAndStatus(Long classEntityId, EnrollmentStatus status);
    boolean existsByClassEntityIdAndStudentId(Long classEntityId, Long studentId);
    boolean existsByClassEntityIdAndStudentIdAndStatus(Long classEntityId, Long studentId, EnrollmentStatus status);
    boolean existsByStudentIdAndStatus(Long studentId, EnrollmentStatus status);
    List<ClassEnrollment> findAllByStudentIdAndStatus(Long studentId, EnrollmentStatus status);
    Optional<ClassEnrollment> findByClassEntityIdAndStudentId(Long classEntityId, Long studentId);
}
