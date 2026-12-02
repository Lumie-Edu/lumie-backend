package com.lumie.classroom.adapter.out.persistence;

import com.lumie.classroom.application.port.out.ClassPersistencePort.AssistantClassRow;
import com.lumie.classroom.domain.entity.ClassEntity;
import com.lumie.classroom.domain.vo.EnrollmentStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

public interface ClassJpaRepository extends JpaRepository<ClassEntity, Long>, JpaSpecificationExecutor<ClassEntity> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM ClassEntity c WHERE c.id = :id")
    Optional<ClassEntity> findByIdWithLock(@Param("id") Long id);

    @Query("""
            SELECT new com.lumie.classroom.api.ClassService$AssignedClass(c.id, c.name)
              FROM ClassEntity c WHERE c.teacherId = :teacherId ORDER BY c.id
            """)
    List<com.lumie.classroom.api.ClassService.AssignedClass> findAssistantClassesByTeacherId(
            @Param("teacherId") long teacherId, Pageable pageable);

    @Query("""
            SELECT new com.lumie.classroom.api.ClassService$AssistantClassName(c.id, c.name)
            FROM ClassEntity c WHERE c.id IN :classIds ORDER BY c.id
            """)
    List<com.lumie.classroom.api.ClassService.AssistantClassName> assistantClassNames(@Param("classIds") List<Long> classIds);

    @Query("SELECT c.id FROM ClassEntity c WHERE c.teacherId = :teacherId ORDER BY c.id")
    List<Long> findAssistantAssignedClassIds(@Param("teacherId") long teacherId, Pageable pageable);

    Page<ClassEntity> findByTeacherId(Long teacherId, Pageable pageable);

    @Query(value = """
        SELECT c
          FROM ClassEntity c
         WHERE c.id IN (
               SELECT e.classEntity.id
                 FROM ClassEnrollment e
                WHERE e.studentId = :studentId
                  AND e.status = :status
         )
        """, countQuery = """
        SELECT COUNT(e)
          FROM ClassEnrollment e
         WHERE e.studentId = :studentId
           AND e.status = :status
        """)
    Page<ClassEntity> findEnrolledClassesByStudentIdAndStatus(
            @Param("studentId") Long studentId,
            @Param("status") EnrollmentStatus status,
            Pageable pageable);

    @Query("SELECT c.teacherId FROM ClassEntity c WHERE lower(c.name) = lower(:name)")
    List<Long> findCurrentTeacherIdsByExactClassName(@Param("name") String name, Pageable pageable);

    @Query("""
            SELECT new com.lumie.classroom.api.ClassEnrollmentApprovalService$ClassTarget(c.id, c.version, c.name)
              FROM ClassEntity c WHERE lower(c.name) = lower(:name) ORDER BY c.id
            """)
    List<com.lumie.classroom.api.ClassEnrollmentApprovalService.ClassTarget> findExactEnrollmentTargets(
            @Param("name") String name, Pageable pageable);

    String ASSISTANT_CLASS = "SELECT new com.lumie.classroom.application.port.out.ClassPersistencePort$AssistantClassRow"
            + "(c.id, c.name, c.createdAt) FROM ClassEntity c";

    @Query(ASSISTANT_CLASS + " WHERE lower(c.name) = lower(:name)")
    Page<AssistantClassRow> findExactAssistantName(
            @Param("name") String name, Pageable pageable);

    @Query(ASSISTANT_CLASS + " WHERE lower(c.name) = lower(:name) AND c.id IN :allowedIds")
    Page<AssistantClassRow> findExactVisibleAssistantName(
            @Param("name") String name, @Param("allowedIds") List<Long> allowedIds, Pageable pageable);

    @Query(ASSISTANT_CLASS + " WHERE c.id = :id")
    Optional<AssistantClassRow> findAssistantClassById(
            @Param("id") Long id);

    List<ClassEntity> findAllByTeacherId(Long teacherId);
    boolean existsByTeacherId(Long teacherId);
}
