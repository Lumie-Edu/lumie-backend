package com.lumie.exam.application.port.out;

import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.vo.ExamSource;
import com.lumie.exam.domain.vo.ExamCategory;
import java.time.Instant;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

import java.util.List;
import java.util.Optional;

/** Application-owned exam persistence operations. */
public interface ExamPersistencePort {

    Optional<Exam> findById(Long id);

    Optional<Exam> findByIdForUpdate(Long id);

    PageResult<Exam> findBySource(ExamSource source, PageQuery pageable);

    PageResult<Exam> findBySourceAndNameContainingIgnoreCase(
            ExamSource source, String name, PageQuery pageable);

    List<Exam> findBySource(ExamSource source);
    PageResult<ChatbotExamRow> findExactName(String name, List<Long> permissionStudentIds, PageQuery pageable);

    PageResult<ChatbotExamRow> findExactNameBySource(String name, ExamSource source, PageQuery pageable);

    Optional<ChatbotExamRow> findChatbotExamById(Long id, ExamSource source);

    boolean existsById(Long id);

    interface ChatbotExamRow {
        Long getId();
        String getName();
        ExamCategory getCategory();
        Instant getCreatedAt();
    }

    Exam save(Exam exam);

    void delete(Exam exam);

    void flush();
}
