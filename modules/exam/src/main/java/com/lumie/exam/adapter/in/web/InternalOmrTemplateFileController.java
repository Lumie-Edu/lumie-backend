package com.lumie.exam.adapter.in.web;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.file.api.FileObjectService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/** HMAC-protected job-scoped blank OMR download grant for grading-svc. */
@RestController
@RequestMapping("/internal/files/worker/omr-template-jobs")
@RequiredArgsConstructor
public class InternalOmrTemplateFileController {
    private static final int EXPIRY_SECONDS = 900;
    private final Reader reader;
    private final FileObjectService files;

    @GetMapping("/{jobId}/download-url")
    public ResponseEntity<DownloadGrant> download(@PathVariable Long jobId) {
        String key = reader.authorizedSourceKey(jobId);
        return ResponseEntity.ok(new DownloadGrant(files.presignedInternalDownloadUrl(key, EXPIRY_SECONDS),
                Instant.now().plusSeconds(EXPIRY_SECONDS)));
    }

    public record DownloadGrant(String downloadUrl, Instant expiresAt) {}

    @Component
    @RequiredArgsConstructor
    static class Reader {
        private final OmrTemplateAnalysisJobPersistencePort jobs;

        @Transactional(readOnly = true)
        public String authorizedSourceKey(Long jobId) {
            var job = jobs.findById(jobId).orElseThrow(() -> new BusinessException(ExamErrorCode.OMR_JOB_NOT_FOUND));
            if (!"PENDING".equals(job.getStatus()) || !job.getTenantSlug().equals(TenantContextHolder.getRequiredTenant())) {
                throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
            }
            return job.getSourceKey();
        }
    }
}
