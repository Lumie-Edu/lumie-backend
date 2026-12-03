package com.lumie.content.application.port.out;

import com.lumie.content.domain.entity.QnaBoard;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface QnaBoardPersistencePort {
    Optional<QnaBoard> findByIdWithComments(Long id);
    Optional<QnaBoard> findById(Long id);
    PageResult<QnaBoard> findByQnaUserId(Long userId, PageQuery pageable);
    PageResult<QnaBoard> findByIsAnsweredFalse(PageQuery pageable);
    PageResult<QnaBoard> findByIsAnswered(Boolean answered, PageQuery pageable);
    Map<Long, Integer> countCommentsByBoardIds(List<Long> boardIds);
    long countByIsAnsweredFalseAndCreatedAtBefore(Instant threshold);
    PageResult<QnaBoard> search(String keyword, List<Long> userIds, Boolean answered, PageQuery pageable);
    PageResult<QnaBoard> searchByUser(Long userId, String keyword, Boolean answered, PageQuery pageable);
    QnaBoard save(QnaBoard board);
    void flush();
    void delete(QnaBoard board);
}
