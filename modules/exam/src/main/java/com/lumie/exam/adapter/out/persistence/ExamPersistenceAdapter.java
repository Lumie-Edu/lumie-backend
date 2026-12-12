package com.lumie.exam.adapter.out.persistence;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.vo.ExamSource;
import lombok.RequiredArgsConstructor;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class ExamPersistenceAdapter implements ExamPersistencePort {

    private final ExamJpaRepository jpaRepository;

    @Override
    public Optional<Exam> findById(Long id) {
        return jpaRepository.findById(id);
    }

    @Override
    public Optional<Exam> findByIdForUpdate(Long id) {
        return jpaRepository.findByIdForUpdate(id);
    }

    @Override
    public PageResult<Exam> findBySource(ExamSource source, PageQuery pageable) {
        return SpringPaging.from(jpaRepository.findBySource(source, SpringPaging.toPageable(pageable)));
    }

    @Override
    public PageResult<Exam> findBySourceAndNameContainingIgnoreCase(
            ExamSource source, String name, PageQuery pageable) {
        return SpringPaging.from(jpaRepository.findBySourceAndNameContainingIgnoreCase(
                source, name, SpringPaging.toPageable(pageable)));
    }

    @Override
    public List<Exam> findBySource(ExamSource source) {
        return jpaRepository.findBySource(source);
    }
    @Override
    public PageResult<ChatbotExamRow> findExactName(String name, List<Long> permissionStudentIds, PageQuery pageable) {
        if (permissionStudentIds == null) {
            return findExactNameBySource(name, ExamSource.EXAM_MANAGEMENT, pageable);
        }
        return permissionStudentIds.isEmpty()
                ? PageResult.of(List.of(), pageable, 0)
                : SpringPaging.from(jpaRepository.findExactVisibleName(name, permissionStudentIds, SpringPaging.toPageable(pageable)));
    }

    @Override
    public PageResult<ChatbotExamRow> findExactNameBySource(String name, ExamSource source, PageQuery pageable) {
        return SpringPaging.from(jpaRepository.findExactNameBySource(name, source, SpringPaging.toPageable(pageable)));
    }

    @Override
    public Optional<ChatbotExamRow> findChatbotExamById(Long id, ExamSource source) {
        return jpaRepository.findChatbotExamById(id, source);
    }

    @Override
    public boolean existsById(Long id) {
        return jpaRepository.existsById(id);
    }

    @Override
    public Exam save(Exam exam) {
        return jpaRepository.save(exam);
    }

    @Override
    public void delete(Exam exam) {
        jpaRepository.delete(exam);
    }

    @Override
    public void flush() {
        jpaRepository.flush();
    }
}
