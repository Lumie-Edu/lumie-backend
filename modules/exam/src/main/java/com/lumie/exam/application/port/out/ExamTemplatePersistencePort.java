package com.lumie.exam.application.port.out;

import com.lumie.exam.domain.entity.ExamTemplate;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

import java.util.List;
import java.util.Optional;

/** Application-owned exam template persistence operations. */
public interface ExamTemplatePersistencePort {

    Optional<ExamTemplate> findById(Long id);

    List<ExamTemplate> findAll();

    PageResult<ExamTemplate> findAll(PageQuery pageable);

    boolean existsById(Long id);

    ExamTemplate save(ExamTemplate template);

    void deleteById(Long id);
}
