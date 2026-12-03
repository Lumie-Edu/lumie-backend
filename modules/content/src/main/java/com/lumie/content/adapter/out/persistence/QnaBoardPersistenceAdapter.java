package com.lumie.content.adapter.out.persistence;
import com.lumie.content.application.port.out.QnaBoardPersistencePort; import com.lumie.content.domain.entity.QnaBoard; import lombok.RequiredArgsConstructor; import com.lumie.common.adapter.paging.SpringPaging; import com.lumie.common.paging.PageQuery; import com.lumie.common.paging.PageResult; import org.springframework.stereotype.Repository; import java.time.Instant; import java.util.*;
@Repository @RequiredArgsConstructor public class QnaBoardPersistenceAdapter implements QnaBoardPersistencePort {
 private final QnaBoardJpaRepository repository;
    @Override
    public Map<Long, Integer> countCommentsByBoardIds(List<Long> boardIds) {
        if (boardIds.isEmpty()) {
            return Map.of();
        }
        return repository.countCommentsByBoardIds(boardIds).stream()
                .collect(java.util.stream.Collectors.toMap(
                        QnaBoardJpaRepository.CommentCount::getBoardId, row -> Math.toIntExact(row.getTotal())));
    }

 @Override public Optional<QnaBoard> findByIdWithComments(Long id){return repository.findByIdWithComments(id);} @Override public Optional<QnaBoard> findById(Long id){return repository.findById(id);} @Override public PageResult<QnaBoard> findByQnaUserId(Long id,PageQuery p){return SpringPaging.from(repository.findByQnaUserId(id,SpringPaging.toPageable(p)));} @Override public PageResult<QnaBoard> findByIsAnsweredFalse(PageQuery p){return SpringPaging.from(repository.findByIsAnsweredFalse(SpringPaging.toPageable(p)));} @Override public PageResult<QnaBoard> findByIsAnswered(Boolean a,PageQuery p){return SpringPaging.from(repository.findByIsAnswered(a,SpringPaging.toPageable(p)));} @Override public long countByIsAnsweredFalseAndCreatedAtBefore(Instant t){return repository.countByIsAnsweredFalseAndCreatedAtBefore(t);} @Override public PageResult<QnaBoard> search(String k,List<Long> ids,Boolean a,PageQuery p){return SpringPaging.from(repository.search(k,ids,a,SpringPaging.toPageable(p)));} @Override public PageResult<QnaBoard> searchByUser(Long id,String k,Boolean a,PageQuery p){return SpringPaging.from(repository.searchByUser(id,k,a,SpringPaging.toPageable(p)));} @Override public QnaBoard save(QnaBoard q){return repository.save(q);} @Override public void flush(){repository.flush();} @Override public void delete(QnaBoard q){repository.delete(q);}
}
