package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.application.port.out.OmrSubmissionPersistencePort;
import com.lumie.exam.domain.entity.OmrSubmission;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class OmrImageFingerprintBackfillService {

    private final OmrSubmissionPersistencePort submissions;
    private final OmrSubmissionService submissionService;
    private final OmrStoragePort storage;

    public BatchResult backfillBatch(Long afterId, int limit) {
        var candidates = submissions.findSucceededWithoutImageSha256After(afterId, limit);
        int updated = 0;
        int failed = 0;
        for (OmrSubmission submission : candidates) {
            try {
                byte[] image = storage.getObject(submission.getOmrImageKey());
                if (submissionService.setImageSha256IfMissing(
                        submission.getId(), OmrImageFingerprint.sha256(image))) {
                    updated++;
                }
            } catch (BusinessException exception) {
                failed++;
                // Keep the row eligible so a transient MinIO failure can be retried by a later batch.
                log.warn("Could not fingerprint legacy OMR submission id={} errorCode={}",
                        submission.getId(), exception.getErrorCode().getCode());
            }
        }
        long remaining = submissions.countSucceededWithoutImageSha256();
        if (!candidates.isEmpty()) {
            log.info("OMR image fingerprint backfill batch scanned={} updated={} failed={} remaining={}",
                    candidates.size(), updated, failed, remaining);
        }
        Long lastScannedId = candidates.isEmpty() ? null : candidates.get(candidates.size() - 1).getId();
        return new BatchResult(candidates.size(), updated, failed, remaining, lastScannedId);
    }

    public record BatchResult(int scanned, int updated, int failed, long remaining, Long lastScannedId) {}
}
