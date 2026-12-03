package com.lumie.classroom.application.port.out;

import com.lumie.classroom.domain.entity.ClassEntity;
import com.lumie.classroom.domain.vo.ClassSearchCriteria;
import java.util.List;
import java.util.Optional;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import com.lumie.classroom.domain.vo.EnrollmentStatus;

public interface ClassPersistencePort {
    Optional<ClassEntity> findByIdWithLock(Long id);
    List<com.lumie.classroom.api.ClassEnrollmentApprovalService.ClassTarget> findExactEnrollmentTargets(
            String name, PageQuery pageable);
    List<com.lumie.classroom.api.ClassService.AssignedClass> findChatbotClassesByTeacherId(long teacherId, PageQuery pageable);

    PageResult<ClassEntity> findByTeacherId(Long teacherId, PageQuery pageable);
    PageResult<ClassEntity> findEnrolledClassesByStudentIdAndStatus(Long studentId, EnrollmentStatus status, PageQuery pageable);
    List<ClassEntity> findAllByTeacherId(Long teacherId);
    boolean existsByTeacherId(Long teacherId);
    PageResult<ClassEntity> findAll(ClassSearchCriteria criteria, PageQuery pageable);
    PageResult<ChatbotClassRow> findExactName(String name, List<Long> allowedClassIds, PageQuery pageable);
    List<com.lumie.classroom.api.ClassService.ChatbotClassName> chatbotClassNames(List<Long> classIds);
    List<Long> findChatbotAssignedClassIds(long teacherId, PageQuery pageable);

    List<Long> findCurrentTeacherIdsByExactClassName(String name, PageQuery pageable);

    Optional<ChatbotClassRow> findChatbotClassById(Long id);

    record ChatbotClassRow(Long id, String name, java.time.Instant createdAt) {}
    Optional<ClassEntity> findById(Long id);
    ClassEntity save(ClassEntity entity);
    void delete(ClassEntity entity);
    List<ClassEntity> findAllById(Iterable<Long> ids);
    long count();
}
