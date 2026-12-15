package com.lumie.exam.application.port.out;

import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.vo.OmrReconciliationStatus;
import com.lumie.exam.domain.vo.OmrQualityReviewStatus;

import java.util.List;
import java.util.Optional;

/** Application-owned OMR submission persistence operations. */
public interface OmrSubmissionPersistencePort {

    Optional<OmrSubmission> findByJobIdAndImageIndex(Long jobId, Integer imageIndex);

    Optional<OmrSubmission> findByJobIdAndImageIndexForUpdate(Long jobId, Integer imageIndex);

    List<OmrSubmission> findByJobIdOrderByImageIndexAsc(Long jobId);

    PageResult<OmrSubmission> findByExamIdAndReconciliationStatusIn(
            Long examId, List<OmrReconciliationStatus> statuses, PageQuery pageable);

    PageResult<OmrSubmission> findGoldenReviewQueue(
            OmrQualityReviewStatus status, boolean todo, boolean includeAll, PageQuery pageable);

    List<OmrSubmission> findSucceededByExamId(Long examId);

    List<OmrSubmission> findByEffectivePhoneNumberAndReconciliationStatus(
            String phoneNumber, OmrReconciliationStatus status);

    List<String> findSourceImageKeysWithoutPermanentCopyByJobId(Long jobId);

    List<OmrSubmission> findSucceededWithoutImageSha256After(Long afterId, int limit);

    long countSucceededWithoutImageSha256();

    boolean setImageSha256IfMissing(Long id, String imageSha256);

    Optional<OmrSubmission> findById(Long id);

    List<OmrSubmission> findByIds(List<Long> ids);

    List<OmrSubmission> saveAll(Iterable<OmrSubmission> submissions);
}
