package com.lumie.exam.adapter.out.persistence;

import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.vo.OmrReconciliationStatus;
import com.lumie.exam.domain.vo.OmrQualityReviewStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OmrSubmissionJpaRepository extends JpaRepository<OmrSubmission, Long> {

    @EntityGraph(attributePaths = {"exam", "questions"})
    Optional<OmrSubmission> findByJobIdAndImageIndex(Long jobId, Integer imageIndex);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select submission from OmrSubmission submission
            where submission.jobId = :jobId
              and submission.imageIndex = :imageIndex
            """)
    Optional<OmrSubmission> findByJobIdAndImageIndexForUpdate(
            @Param("jobId") Long jobId,
            @Param("imageIndex") Integer imageIndex);

    @EntityGraph(attributePaths = {"exam", "questions"})
    List<OmrSubmission> findByJobIdOrderByImageIndexAsc(Long jobId);

    @EntityGraph(attributePaths = "exam")
    Page<OmrSubmission> findByExamIdAndReconciliationStatusIn(
            Long examId, List<OmrReconciliationStatus> statuses, Pageable pageable);

    @EntityGraph(attributePaths = "exam")
    @Query("""
            select submission from OmrSubmission submission
            where submission.gradingStatus = com.lumie.exam.domain.vo.OmrGradingStatus.SUCCEEDED
              and submission.omrImageKey is not null
              and (submission.imageSha256 is null or submission.id = (
                   select min(duplicate.id) from OmrSubmission duplicate
                   where duplicate.imageSha256 = submission.imageSha256))
              and (:includeAll = true
                   or (:todo = true and submission.qualityReviewStatus is null)
                   or (:status is not null and submission.qualityReviewStatus = :status))
            """)
    Page<OmrSubmission> findGoldenReviewQueue(
            @Param("status") OmrQualityReviewStatus status,
            @Param("todo") boolean todo,
            @Param("includeAll") boolean includeAll,
            Pageable pageable);

    @EntityGraph(attributePaths = {"exam", "questions"})
    @Query("""
            select submission from OmrSubmission submission
            where submission.exam.id = :examId
              and submission.gradingStatus = com.lumie.exam.domain.vo.OmrGradingStatus.SUCCEEDED
            order by submission.createdAt, submission.id
            """)
    List<OmrSubmission> findSucceededByExamId(@Param("examId") Long examId);

    @EntityGraph(attributePaths = {"exam", "questions"})
    @Query("""
            select submission from OmrSubmission submission
            where submission.reconciliationStatus = :status
              and ((submission.reconciliationPhoneNumber is not null
                    and submission.reconciliationPhoneNumber = :phoneNumber)
                   or (submission.reconciliationPhoneNumber is null
                    and submission.ocrPhoneNumber = :phoneNumber))
            """)
    List<OmrSubmission> findByEffectivePhoneNumberAndReconciliationStatus(
            @Param("phoneNumber") String phoneNumber,
            @Param("status") OmrReconciliationStatus status);

    @Query("""
            select submission.sourceImageKey from OmrSubmission submission
            where submission.jobId = :jobId
              and submission.gradingStatus = com.lumie.exam.domain.vo.OmrGradingStatus.FAILED
              and submission.reconciliationReason = 'IMAGE_PERSISTENCE_FAILED'
            """)
    List<String> findSourceImageKeysWithoutPermanentCopyByJobId(@Param("jobId") Long jobId);

    @Query("""
            select submission from OmrSubmission submission
            where submission.gradingStatus = com.lumie.exam.domain.vo.OmrGradingStatus.SUCCEEDED
              and submission.omrImageKey is not null
              and submission.imageSha256 is null
              and submission.id > :afterId
            order by submission.id
            """)
    List<OmrSubmission> findSucceededWithoutImageSha256After(@Param("afterId") Long afterId, Pageable pageable);

    long countByGradingStatusAndOmrImageKeyIsNotNullAndImageSha256IsNull(
            com.lumie.exam.domain.vo.OmrGradingStatus gradingStatus);
}
