package com.lumie.classroom.adapter.out.persistence;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.classroom.application.port.out.ClassPersistencePort;
import com.lumie.classroom.domain.entity.ClassEntity;
import com.lumie.classroom.domain.vo.ClassSearchCriteria;
import com.lumie.classroom.domain.vo.EnrollmentStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import jakarta.persistence.criteria.Predicate;

@Component
@RequiredArgsConstructor
public class ClassPersistenceAdapter implements ClassPersistencePort {
    private final ClassJpaRepository repository;

    @Override public Optional<ClassEntity> findByIdWithLock(Long id) { return repository.findByIdWithLock(id); }

    @Override
    public List<com.lumie.classroom.api.ClassEnrollmentApprovalService.ClassTarget> findExactEnrollmentTargets(
            String name, PageQuery pageable) {
        return repository.findExactEnrollmentTargets(name, SpringPaging.toPageable(pageable));
    }
    @Override
    public List<com.lumie.classroom.api.ClassService.AssignedClass> findChatbotClassesByTeacherId(
            long teacherId, PageQuery pageable) {
        return repository.findChatbotClassesByTeacherId(teacherId, SpringPaging.toPageable(pageable));
    }

    @Override public PageResult<ClassEntity> findByTeacherId(Long teacherId, PageQuery pageable) {
        return SpringPaging.from(repository.findByTeacherId(teacherId, SpringPaging.toPageable(pageable)));
    }
    @Override public PageResult<ClassEntity> findEnrolledClassesByStudentIdAndStatus(
            Long studentId, EnrollmentStatus status, PageQuery pageable) {
        return SpringPaging.from(repository.findEnrolledClassesByStudentIdAndStatus(studentId, status, SpringPaging.toPageable(pageable)));
    }
    @Override public List<ClassEntity> findAllByTeacherId(Long teacherId) {
        return repository.findAllByTeacherId(teacherId);
    }
    @Override public boolean existsByTeacherId(Long teacherId) { return repository.existsByTeacherId(teacherId); }
    @Override public PageResult<ClassEntity> findAll(ClassSearchCriteria criteria, PageQuery pageable) {
        return SpringPaging.from(repository.findAll(specification(criteria), SpringPaging.toPageable(pageable)));
    }
    @Override
    public PageResult<ChatbotClassRow> findExactName(String name, List<Long> allowedClassIds, PageQuery pageable) {
        if (allowedClassIds == null) return SpringPaging.from(repository.findExactChatbotName(name, SpringPaging.toPageable(pageable)));
        if (allowedClassIds.isEmpty()) return PageResult.of(List.of(), pageable, 0);
        return SpringPaging.from(repository.findExactVisibleChatbotName(name, allowedClassIds, SpringPaging.toPageable(pageable)));
    }

    @Override
    public List<com.lumie.classroom.api.ClassService.ChatbotClassName> chatbotClassNames(List<Long> classIds) {
        return repository.chatbotClassNames(classIds);
    }

    @Override
    public List<Long> findChatbotAssignedClassIds(long teacherId, PageQuery pageable) {
        return repository.findChatbotAssignedClassIds(teacherId, SpringPaging.toPageable(pageable));
    }

    @Override
    public List<Long> findCurrentTeacherIdsByExactClassName(String name, PageQuery pageable) {
        return repository.findCurrentTeacherIdsByExactClassName(name, SpringPaging.toPageable(pageable));
    }

    @Override
    public Optional<ChatbotClassRow> findChatbotClassById(Long id) {
        return repository.findChatbotClassById(id);
    }

    @Override public Optional<ClassEntity> findById(Long id) { return repository.findById(id); }
    @Override public ClassEntity save(ClassEntity entity) { return repository.save(entity); }
    @Override public void delete(ClassEntity entity) { repository.delete(entity); }
    @Override public List<ClassEntity> findAllById(Iterable<Long> ids) { return repository.findAllById(ids); }
    @Override public long count() { return repository.count(); }

    private Specification<ClassEntity> specification(ClassSearchCriteria criteria) {
        return (root, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (criteria.teacherId() != null) {
                predicates.add(builder.equal(root.get("teacherId"), criteria.teacherId()));
            }
            if (criteria.search() != null && !criteria.search().isBlank()) {
                predicates.add(builder.like(builder.lower(root.get("name")),
                        "%" + criteria.search().toLowerCase(Locale.ROOT) + "%"));
            }
            return builder.and(predicates.toArray(new Predicate[0]));
        };
    }
}
