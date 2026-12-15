package com.lumie.exam.application.service;

import com.lumie.file.api.FileObjectKeyFactory;
import com.lumie.exam.application.dto.request.OmrGradingCallbackRequest;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.domain.entity.OmrGradingJob;
import com.lumie.exam.application.port.out.OmrGradingJobPersistencePort;
import com.lumie.exam.domain.vo.JobStatus;
import com.lumie.common.tenant.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class OmrGradingJobProcessor {

    private final OmrStoragePort storagePort;
    private final OmrGradingJobPersistencePort jobRepository;
    private final Tx tx;

    public void processGradingCallback(OmrGradingCallbackRequest request) {
        log.info("Processing grading callback: jobId={}, imageIndex={}/{}, success={}",
                request.jobId(), request.imageIndex() + 1, request.totalImages(), request.success());

        boolean transitioned = recordCallbackBeforeFinalize(request);
        if (!transitioned) {
            log.info("Duplicate or terminal OMR callback skipped mutation: jobId={}, imageIndex={}",
                    request.jobId(), request.imageIndex());
        }
        finalizeAndCleanupIfDone(request);
    }

    private void finalizeAndCleanupIfDone(OmrGradingCallbackRequest request) {
        if (tx.finalizeIfDone(request.jobId(), request.totalImages())) {
            log.info("OMR grading job reached terminal state: jobId={}", request.jobId());
            cleanupImages(request.jobId());
        }
    }

    private boolean recordCallbackBeforeFinalize(OmrGradingCallbackRequest request) {
        if (!tx.isOpenJob(request.jobId())) {
            log.warn("Late OMR callback skipped for terminal or missing job: jobId={}, imageIndex={}",
                    request.jobId(), request.imageIndex());
            return false;
        }

        tx.markProcessing(request.jobId());

        if (request.success()) {
            // Phase 1 (read tx): resolve the immutable submission and its unique image key.
            Tx.SuccessPrep prep = tx.prepareSuccess(request);

            // Phase 2 (no tx): copy image in MinIO. A failed copy keeps the source image for recovery.
            StoredImage storedImage;
            try {
                storedImage = copyImage(prep.sourceImageKey(), prep.permanentKey());
            } catch (Exception e) {
                log.warn("Failed to copy OMR image to permanent path: {}", prep.permanentKey(), e);
                return tx.recordFail(request.jobId(), request.imageIndex(), "IMAGE_PERSISTENCE_FAILED");
            }

            // Phase 3 (write tx): persist raw submission, then conditionally project it.
            return tx.saveSuccess(request, prep, storedImage.permanentKey(), storedImage.imageSha256());
        }
        String reason = request.error() == null ? "OMR_GRADING_FAILED" : request.error().substring(0, Math.min(100, request.error().length()));
        return tx.recordFail(request.jobId(), request.imageIndex(), reason);
    }

    private StoredImage copyImage(String sourceImageKey, String permanentKey) {
        byte[] imageData = storagePort.getObject(sourceImageKey);
        String imageSha256 = OmrImageFingerprint.sha256(imageData);
        storagePort.putObject(permanentKey, imageData, "image/png");
        return new StoredImage(permanentKey, imageSha256);
    }

    record StoredImage(String permanentKey, String imageSha256) {}

    private void cleanupImages(Long jobId) {
        try {
            OmrGradingJob job = jobRepository.findById(jobId).orElse(null);
            if (job != null && job.getImageKeys() != null) {
                List<String> retainedSourceKeys = tx.getSourceImageKeysWithoutPermanentCopy(jobId);
                List<String> cleanupKeys = job.getImageKeys().stream()
                        .filter(key -> !retainedSourceKeys.contains(key))
                        .toList();
                if (!cleanupKeys.isEmpty()) {
                    storagePort.deleteObjects(cleanupKeys);
                    log.info("Cleaned up {} MinIO images for job: {}", cleanupKeys.size(), jobId);
                }
                if (!retainedSourceKeys.isEmpty()) {
                    log.warn("Retained {} OMR source images without a permanent copy for job: {}",
                            retainedSourceKeys.size(), jobId);
                }
            }
        } catch (Exception e) {
            log.warn("Failed to cleanup MinIO images for job: {}", jobId, e);
        }
    }

    /** All DB-touching operations, each in their own transaction scope. */
    @Component
    @RequiredArgsConstructor
    static class Tx {

        record SuccessPrep(String sourceImageKey, String permanentKey) {}

        private final OmrGradingJobPersistencePort jobRepository;
        private final OmrSubmissionService submissionService;

        @Transactional
        public void markProcessing(Long jobId) {
            jobRepository.startProcessingIfPending(jobId);
        }

        @Transactional(readOnly = true)
        public boolean isOpenJob(Long jobId) {
            return jobRepository.existsByIdAndStatusIn(
                    jobId,
                    List.of(JobStatus.PENDING, JobStatus.PROCESSING)
            );
        }

        @Transactional
        public boolean finalizeIfDone(Long jobId, int totalImages) {
            return jobRepository.tryFinalize(jobId, totalImages);
        }

        @Transactional(readOnly = true)
        public SuccessPrep prepareSuccess(OmrGradingCallbackRequest request) {
            var submission = submissionService.getSubmission(request.jobId(), request.imageIndex());
            String tenantId = TenantContextHolder.toStorageTenantId(request.tenantSlug());
            String permanentKey = FileObjectKeyFactory.omrSubmission(tenantId, submission.getId());
            return new SuccessPrep(submission.getSourceImageKey(), permanentKey);
        }

        @Transactional
        public boolean saveSuccess(
                OmrGradingCallbackRequest request, SuccessPrep prep, String permanentKey, String imageSha256) {
            boolean transitioned = submissionService.completeIfPending(
                    request.jobId(), request.imageIndex(), request, permanentKey, imageSha256);
            if (transitioned) {
                jobRepository.incrementSuccess(request.jobId());
            }
            return transitioned;
        }

        @Transactional
        public boolean recordFail(Long jobId, int imageIndex, String reason) {
            boolean transitioned = submissionService.failIfPending(jobId, imageIndex, reason);
            if (transitioned) {
                jobRepository.incrementFail(jobId);
            }
            return transitioned;
        }

        @Transactional(readOnly = true)
        public List<String> getSourceImageKeysWithoutPermanentCopy(Long jobId) {
            return submissionService.getSourceImageKeysWithoutPermanentCopy(jobId);
        }
    }
}
