package com.lumie.exam.adapter.out.persistence;

import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.vo.ExamSource;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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
    public Page<Exam> findBySource(ExamSource source, Pageable pageable) {
        return jpaRepository.findBySource(source, pageable);
    }

    @Override
    public List<Exam> findBySource(ExamSource source) {
        return jpaRepository.findBySource(source);
    }
    @Override
    public Page<AssistantExamRow> findExactName(String name, List<Long> permissionStudentIds, Pageable pageable) {
        if (permissionStudentIds == null) {
            return findExactNameBySource(name, ExamSource.EXAM_MANAGEMENT, pageable);
        }
        return permissionStudentIds.isEmpty()
                ? Page.empty(pageable)
                : jpaRepository.findExactVisibleName(name, permissionStudentIds, pageable);
    }

    @Override
    public Page<AssistantExamRow> findExactNameBySource(String name, ExamSource source, Pageable pageable) {
        return jpaRepository.findExactNameBySource(name, source, pageable);
    }

    @Override
    public Optional<AssistantExamRow> findAssistantExamById(Long id, ExamSource source) {
        return jpaRepository.findAssistantExamById(id, source);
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
