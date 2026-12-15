package com.lumie.exam.adapter.out.persistence;

import com.lumie.common.adapter.paging.SpringPaging;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.exam.application.port.out.OmrSubmissionPersistencePort;
import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.vo.OmrGradingStatus;
import com.lumie.exam.domain.vo.OmrQualityReviewStatus;
import com.lumie.exam.domain.vo.OmrReconciliationStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class OmrSubmissionPersistenceAdapter implements OmrSubmissionPersistencePort {

    private final OmrSubmissionJpaRepository jpaRepository;

    @Override public Optional<OmrSubmission> findByJobIdAndImageIndex(Long jobId, Integer imageIndex) {
        return jpaRepository.findByJobIdAndImageIndex(jobId, imageIndex);
    }
    @Override public Optional<OmrSubmission> findByJobIdAndImageIndexForUpdate(Long jobId, Integer imageIndex) {
        return jpaRepository.findByJobIdAndImageIndexForUpdate(jobId, imageIndex);
    }
    @Override public List<OmrSubmission> findByJobIdOrderByImageIndexAsc(Long jobId) {
        return jpaRepository.findByJobIdOrderByImageIndexAsc(jobId);
    }
    @Override public PageResult<OmrSubmission> findByExamIdAndReconciliationStatusIn(
            Long examId, List<OmrReconciliationStatus> statuses, PageQuery pageable) {
        return SpringPaging.from(jpaRepository.findByExamIdAndReconciliationStatusIn(
                examId, statuses, SpringPaging.toPageable(pageable)));
    }
    @Override public PageResult<OmrSubmission> findGoldenReviewQueue(
            OmrQualityReviewStatus status, boolean todo, boolean includeAll, PageQuery pageable) {
        return SpringPaging.from(jpaRepository.findGoldenReviewQueue(
                status, todo, includeAll, SpringPaging.toPageable(pageable)));
    }
    @Override public List<OmrSubmission> findSucceededByExamId(Long examId) {
        return jpaRepository.findSucceededByExamId(examId);
    }
    @Override public List<OmrSubmission> findByEffectivePhoneNumberAndReconciliationStatus(
            String phoneNumber, OmrReconciliationStatus status) {
        return jpaRepository.findByEffectivePhoneNumberAndReconciliationStatus(phoneNumber, status);
    }
    @Override public List<String> findSourceImageKeysWithoutPermanentCopyByJobId(Long jobId) {
        return jpaRepository.findSourceImageKeysWithoutPermanentCopyByJobId(jobId);
    }
    @Override @Transactional(readOnly = true)
    public List<OmrSubmission> findSucceededWithoutImageSha256After(Long afterId, int limit) {
        return jpaRepository.findSucceededWithoutImageSha256After(afterId, PageRequest.of(0, limit));
    }
    @Override @Transactional(readOnly = true)
    public long countSucceededWithoutImageSha256() {
        return jpaRepository.countByGradingStatusAndOmrImageKeyIsNotNullAndImageSha256IsNull(OmrGradingStatus.SUCCEEDED);
    }
    @Override @Transactional public boolean setImageSha256IfMissing(Long id, String imageSha256) {
        OmrSubmission submission = jpaRepository.findById(id).orElse(null);
        return submission != null && submission.setImageSha256(imageSha256);
    }
    @Override public Optional<OmrSubmission> findById(Long id) { return jpaRepository.findById(id); }
    @Override public List<OmrSubmission> findByIds(List<Long> ids) { return jpaRepository.findAllById(ids); }
    @Override public List<OmrSubmission> saveAll(Iterable<OmrSubmission> submissions) {
        return jpaRepository.saveAll(submissions);
    }
}
