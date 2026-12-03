package com.lumie.exam.adapter.out.persistence;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.exam.application.port.out.ExamTemplatePersistencePort;
import com.lumie.exam.domain.entity.ExamTemplate;
import lombok.RequiredArgsConstructor;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class ExamTemplatePersistenceAdapter implements ExamTemplatePersistencePort {

    private final ExamTemplateJpaRepository jpaRepository;

    @Override public Optional<ExamTemplate> findById(Long id) { return jpaRepository.findById(id); }
    @Override public List<ExamTemplate> findAll() { return jpaRepository.findAll(); }
    @Override public PageResult<ExamTemplate> findAll(PageQuery pageable) { return SpringPaging.from(jpaRepository.findAll(SpringPaging.toPageable(pageable))); }
    @Override public boolean existsById(Long id) { return jpaRepository.existsById(id); }
    @Override public ExamTemplate save(ExamTemplate template) { return jpaRepository.save(template); }
    @Override public void deleteById(Long id) { jpaRepository.deleteById(id); }
}
