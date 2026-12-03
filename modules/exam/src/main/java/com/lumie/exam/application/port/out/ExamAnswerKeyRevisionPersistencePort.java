package com.lumie.exam.application.port.out;

import com.lumie.exam.domain.entity.ExamAnswerKeyRevision;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

public interface ExamAnswerKeyRevisionPersistencePort {

    ExamAnswerKeyRevision save(ExamAnswerKeyRevision revision);

    ExamAnswerKeyRevision saveAndFlush(ExamAnswerKeyRevision revision);

    PageResult<ExamAnswerKeyRevision> findByExamId(Long examId, PageQuery pageable);
}
