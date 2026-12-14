package com.lumie.exam.application.service;

import com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback;
import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/** Apply exactly one tenant/source-bound callback; stale results are ignored. */
@Service
@RequiredArgsConstructor
public class OmrTemplateCallbackProcessor {
    private final OmrTemplateAnalysisJobPersistencePort jobs;

    @Transactional
    public boolean process(OmrTemplateAnalysisCallback callback) {
        if (callback == null || callback.jobId() == null || callback.examId() == null
                || callback.schemaVersion() != 1 || callback.success() == null) return false;
        var job = jobs.findByIdForUpdate(callback.jobId()).orElse(null);
        if (job == null || !"PENDING".equals(job.getStatus())
                || !Objects.equals(job.getTenantSlug(), callback.tenantSlug())
                || !Objects.equals(job.getSourceDigest(), callback.sourceDigest())
                || !Objects.equals(job.callbackCorrelationId(), callback.examId())) return false;
        var registration = job.getRegistration();
        if (Boolean.FALSE.equals(callback.success())) {
            registration.failAnalysis(job.getGeneration(), job.getSourceDigest());
            return job.fail();
        }
        if (callback.draft() == null) return false;
        var document = callback.draft().toDocument();
        boolean applied = registration.completeAnalysis(job.getGeneration(), job.getSourceDigest(), document);
        job.complete(); // stale jobs still become terminal without replacing the current draft
        return applied;
    }
}
