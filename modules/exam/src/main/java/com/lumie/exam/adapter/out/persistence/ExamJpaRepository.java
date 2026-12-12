package com.lumie.exam.adapter.out.persistence;

import com.lumie.exam.application.port.out.ExamPersistencePort.ChatbotExamRow;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.vo.ExamSource;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ExamJpaRepository extends JpaRepository<Exam, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select exam from Exam exam where exam.id = :id")
    Optional<Exam> findByIdForUpdate(@Param("id") Long id);

    Page<Exam> findBySource(ExamSource source, Pageable pageable);

    Page<Exam> findBySourceAndNameContainingIgnoreCase(
            ExamSource source, String name, Pageable pageable);

    List<Exam> findBySource(ExamSource source);
    @Query("""
        select e.id as id, e.name as name, e.category as category, e.createdAt as createdAt
        from Exam e where upper(e.name) = upper(:name) and e.source = :source
        """)
    Page<ChatbotExamRow> findExactNameBySource(
            @Param("name") String name, @Param("source") ExamSource source, Pageable pageable);

    @Query("""
        select e.id as id, e.name as name, e.category as category, e.createdAt as createdAt
        from Exam e where lower(e.name) = lower(:name)
            and e.source = com.lumie.exam.domain.vo.ExamSource.EXAM_MANAGEMENT and exists (
            select r.id from ExamResult r where r.exam = e
                and r.studentDeleted = false and r.studentId in :students
        )
        """)
    Page<ChatbotExamRow> findExactVisibleName(
            @Param("name") String name, @Param("students") List<Long> students, Pageable pageable);

    @Query("""
        select e.id as id, e.name as name, e.category as category, e.createdAt as createdAt
        from Exam e where e.id = :id and e.source = :source
        """)
    Optional<ChatbotExamRow> findChatbotExamById(@Param("id") Long id, @Param("source") ExamSource source);
}
