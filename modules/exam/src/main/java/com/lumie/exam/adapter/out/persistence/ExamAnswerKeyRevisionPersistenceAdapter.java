package com.lumie.exam.adapter.out.persistence;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.exam.application.port.out.ExamAnswerKeyRevisionPersistencePort;
import com.lumie.exam.domain.entity.ExamAnswerKeyRevision;
import lombok.RequiredArgsConstructor;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ExamAnswerKeyRevisionPersistenceAdapter implements ExamAnswerKeyRevisionPersistencePort {

    private final ExamAnswerKeyRevisionJpaRepository jpaRepository;

    @Override
    public ExamAnswerKeyRevision save(ExamAnswerKeyRevision revision) {
        return jpaRepository.save(revision);
    }

    @Override
    public ExamAnswerKeyRevision saveAndFlush(ExamAnswerKeyRevision revision) {
        return jpaRepository.saveAndFlush(revision);
    }

    @Override
    public PageResult<ExamAnswerKeyRevision> findByExamId(Long examId, PageQuery pageable) {
        return SpringPaging.from(jpaRepository.findByExamId(examId, SpringPaging.toPageable(pageable)));
    }
}
