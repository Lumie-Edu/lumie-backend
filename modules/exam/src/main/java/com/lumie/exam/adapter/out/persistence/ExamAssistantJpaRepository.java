package com.lumie.exam.adapter.out.persistence;

import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.ExamSource;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import com.lumie.exam.domain.vo.JobStatus;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

interface ExamAssistantJpaRepository extends Repository<Exam, Long> {
    interface UnlinkedResultColumns {
        String getPhone();
        boolean getStudentDeleted();
    }

    @Query(value = """
            select r.phone_number as phone, r.student_deleted as "studentDeleted"
            from exam_results r
            join exams e on e.id = r.exam_id and e.tenant_id = r.tenant_id
            where r.exam_id = :examId and r.student_id is null and e.source = 'EXAM_MANAGEMENT'
            order by r.id limit :limit
            """, nativeQuery = true)
    List<UnlinkedResultColumns> unlinkedResultIdentities(@Param("examId") long examId, @Param("limit") int limit);

    @Query(value = """
        SELECT id, name, source
        FROM exams
        WHERE lower(name) = lower(:name) AND source = :purpose
        ORDER BY id
        LIMIT 21
        """, nativeQuery = true)
    List<ExamColumns> findPurposeExams(@Param("name") String name, @Param("purpose") String purpose);

    @Query("""
        SELECT e.id AS id, e.name AS name, e.source AS source
        FROM Exam e WHERE e.id = :id AND e.source = :purpose
        """)
    Optional<PurposeColumns> purposeExam(@Param("id") long id, @Param("purpose") ExamSource purpose);

    @Query("""
        SELECT e.category AS category, e.gradingType AS mode, e.gradeScale AS scale
        FROM Exam e WHERE e.id = :id
        """)
    Optional<GradingColumns> gradingSettings(@Param("id") long examId);

    @Query("""
        SELECT e.category AS category, e.passScore AS passScore
        FROM Exam e WHERE e.id = :id
        """)
    Optional<PassColumns> passSettings(@Param("id") long examId);

    @Query(value = """
        SELECT count(*) AS "resultCount", count(*) FILTER (WHERE total_score >= :passScore) AS "passingCount"
        FROM exam_results WHERE exam_id = :examId
        """, nativeQuery = true)
    PassRateColumns passRateCounts(@Param("examId") long examId, @Param("passScore") int passScore);

    @Query(value = """
        select total_score from exam_results
        where id = :resultId and exam_id = :examId and student_id = :studentId and not student_deleted
        """, nativeQuery = true)
    Optional<Integer> officialLinkedScore(
            @Param("examId") long examId, @Param("studentId") long studentId, @Param("resultId") long resultId);

    @Query(value = """
        select distinct student_id from exam_results
        where exam_id = :examId and student_id is not null and not student_deleted
        order by student_id limit :limit
        """, nativeQuery = true)
    List<Long> reportStudentIds(@Param("examId") long examId, @Param("limit") int limit);

    @Query(value = """
        select count(*) as "resultCount", round(avg(total_score), 1) as "averageScore"
        from exam_results where exam_id = :examId
        """, nativeQuery = true)
    OfficialAverageColumns officialAverage(@Param("examId") long examId);

    interface OfficialAverageColumns {
        long getResultCount();
        java.math.BigDecimal getAverageScore();
    }

    interface PassRateColumns {
        long getResultCount();
        long getPassingCount();
    }

    @Query(value = """
        SELECT COALESCE(SUM(CAST(scores.value AS integer)), 0)
        FROM exams e CROSS JOIN LATERAL jsonb_each_text(e.question_scores) scores
        WHERE e.id = :id
        """, nativeQuery = true)
    int maximumScore(@Param("id") long examId);

    @Query(value = """
        SELECT total_score AS score, count(*) AS "scoreCount",
            CAST(sum(count(*)) OVER () AS bigint) AS total
        FROM exam_results
        WHERE exam_id = :id
        GROUP BY total_score
        ORDER BY total_score DESC
        LIMIT :limit
        """, nativeQuery = true)
    List<ScoreCountColumns> scoreDistribution(@Param("id") long examId, @Param("limit") int limit);

    @Query(value = """
        WITH scores AS (
            SELECT total_score AS score, count(*) AS score_count,
                   count(*) FILTER (WHERE student_id IN (:studentIds)) AS class_count
            FROM exam_results
            WHERE exam_id = :id
            GROUP BY total_score
        ), ranked AS (
            SELECT score, class_count,
                   cast(sum(score_count) OVER () AS bigint) AS total,
                   cast(coalesce(sum(score_count) OVER (
                       ORDER BY score DESC ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
                   ), 0) AS bigint) AS higher
            FROM scores
        )
        SELECT score, class_count AS "classCount", total, higher
        FROM ranked WHERE class_count > 0 ORDER BY score DESC LIMIT :limit
        """, nativeQuery = true)
    List<RankedClassScoreColumns> rankedClassScores(@Param("id") long examId,
            @Param("studentIds") List<Long> studentIds, @Param("limit") int limit);

    interface RankedClassScoreColumns {
        int getScore();
        long getClassCount();
        long getTotal();
        long getHigher();
    }

    @Query(value = """
        SELECT COUNT(*) AS total,
            COUNT(*) FILTER (WHERE total_score > :score) AS higher,
            COUNT(*) FILTER (WHERE total_score = :score) AS equal
        FROM exam_results
        WHERE exam_id = :id
        """, nativeQuery = true)
    ScoreRankColumns scoreRank(@Param("id") long examId, @Param("score") int score);

    @Query(value = """
        SELECT COUNT(*) FROM exam_results WHERE exam_id = :id AND total_score = :score
        """, nativeQuery = true)
    long exactScoreCount(@Param("id") long examId, @Param("score") int score);

    @Query(value = "SELECT EXISTS (SELECT 1 FROM omr_grading_jobs WHERE id = :id)", nativeQuery = true)
    boolean omrJobExists(@Param("id") long jobId);

    @Query("""
        SELECT j.id AS jobId, j.status AS state, j.totalImages AS total, j.processedImages AS processed,
            j.successCount AS succeeded, j.failCount AS failed
        FROM OmrGradingJob j WHERE j.id = :id
        """)
    Optional<OmrColumns> omrStatus(@Param("id") long jobId);

    @Query(value = "SELECT EXISTS (SELECT 1 FROM report_generation_jobs WHERE id = :id)", nativeQuery = true)
    boolean reportJobExists(@Param("id") long jobId);

    @Query("""
        SELECT j.id AS jobId, j.exam.id AS examId, j.status AS state,
            CASE WHEN j.zipFileKey IS NULL OR trim(j.zipFileKey) = '' THEN false ELSE true END AS archiveStored,
            j.zipExpiresAt AS expiresAt
        FROM ReportGenerationJob j WHERE j.id = :id
        """)
    Optional<ReportColumns> reportArchive(@Param("id") long jobId);

    interface ExamColumns {
        long getId();
        String getName();
        String getSource();
    }
    interface PurposeColumns {
        long getId();
        String getName();
        ExamSource getSource();
    }
    interface GradingColumns {
        ExamCategory getCategory();
        GradingType getMode();
        GradeScale getScale();
    }
    interface PassColumns {
        ExamCategory getCategory();
        Integer getPassScore();
    }
    interface ScoreCountColumns {
        int getScore();
        long getScoreCount();
        long getTotal();
    }
    interface ScoreRankColumns {
        long getTotal();
        long getHigher();
        long getEqual();
    }
    interface OmrColumns {
        long getJobId();
        JobStatus getState();
        int getTotal();
        int getProcessed();
        int getSucceeded();
        int getFailed();
    }
    interface ReportColumns {
        long getJobId();
        long getExamId();
        JobStatus getState();
        boolean getArchiveStored();
        Instant getExpiresAt();
    }
}
