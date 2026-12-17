package com.lumie.exam.application.service;

import com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback;
import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.application.port.out.OmrServicePort;
import com.lumie.exam.domain.vo.OmrIssue;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.entity.OmrTemplateAnalysisJob;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import com.lumie.file.api.FileObjectKeyFactory;
import com.lumie.common.tenant.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/** Apply exactly one tenant/source-bound callback; stale results are ignored. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OmrTemplateCallbackProcessor {
    private final Tx tx;
    private final OmrStoragePort storage;
    private final OmrServicePort grading;

    public boolean process(OmrTemplateAnalysisCallback callback) {
        if (callback == null || callback.jobId() == null || callback.examId() == null
                || callback.schemaVersion() != 1 || callback.success() == null) return false;
        if (!callback.success()) {
            String code = callback.errorCode() == null ? "TEMPLATE_ANALYSIS_FAILED" : callback.errorCode();
            return tx.apply(callback, null, List.of(OmrIssue.of(code)));
        }
        var draft = callback.draft();
        if (draft == null) return false;
        var source = tx.source(callback);
        if (source == null) return false;
        byte[] raw = storage.getObject(source.key());
        if (!OmrTemplateService.sha256(raw).equals(callback.sourceDigest())) {
            return tx.apply(callback, null, List.of(OmrIssue.of("REFERENCE_INVALID")));
        }
        OmrPrintSheet.Rendered rendered;
        try {
            var document = draft.toDocument();
            if (draft.cornerMarks() != null) {
                rendered = new OmrPrintSheet.Rendered(new OmrPrintSheet(raw, null), document);
            } else {
                var input = ImageIO.read(new ByteArrayInputStream(raw));
                if (input == null) return tx.apply(callback, null, List.of(OmrIssue.of("REFERENCE_INVALID")));
                rendered = OmrPrintSheet.render(input, source.key().endsWith(".png"), document);
            }
        } catch (IOException | BusinessException exception) {
            return tx.apply(callback, null, List.of(OmrIssue.of("LAYOUT_INVALID")));
        }
        var image = rendered.image();
        String digest = OmrTemplateService.sha256(image.bytes());
        List<OmrIssue> issues;
        try {
            issues = grading.validateForm(image.bytes(), callback.tenantSlug(), digest, rendered.document(), null);
        } catch (BusinessException exception) {
            log.warn("OMR validation unavailable for analysis job {}", callback.jobId());
            return tx.apply(callback, null, List.of(OmrIssue.of("VALIDATION_UNAVAILABLE")));
        }
        if (issues.stream().anyMatch(issue -> !issue.editable())) {
            return tx.apply(callback, null, issues);
        }
        if (draft.cornerMarks() != null) {
            return tx.apply(callback, new Prepared(source.key(), digest, rendered.document()), issues);
        }
        String key = FileObjectKeyFactory.file(TenantContextHolder.toStorageTenantId(callback.tenantSlug()),
                "omr/library/" + source.formId(), UUID.randomUUID(),
                image.mime().equals("image/png") ? "image.png" : "image.jpg");
        var sheet = new Prepared(key, digest, rendered.document());
        storage.putObject(key, image.bytes(), image.mime());
        boolean applied = false;
        try {
            applied = tx.apply(callback, sheet, issues);
            return applied;
        } finally {
            try {
                storage.deleteObjects(List.of(applied ? source.key() : key));
            } catch (RuntimeException exception) {
                log.warn("Unable to clean up unused OMR source", exception);
            }
        }
    }

    record Source(String key, Long formId) {}
    record Prepared(String key, String digest, OmrTemplateDocument document) {}

    @Component
    @RequiredArgsConstructor
    static class Tx {
        private final OmrTemplateAnalysisJobPersistencePort jobs;

        private static boolean matches(OmrTemplateAnalysisJob job, OmrTemplateAnalysisCallback callback) {
            return job != null && "PENDING".equals(job.getStatus())
                    && Objects.equals(job.getTenantSlug(), callback.tenantSlug())
                    && Objects.equals(job.getSourceDigest(), callback.sourceDigest())
                    && Objects.equals(job.callbackCorrelationId(), callback.examId());
        }

        @Transactional(readOnly = true)
        public Source source(OmrTemplateAnalysisCallback callback) {
            var job = jobs.findById(callback.jobId()).orElse(null);
            return matches(job, callback) ? new Source(job.getSourceKey(), job.getRegistration().getId()) : null;
        }

        @Transactional
        public boolean apply(OmrTemplateAnalysisCallback callback, Prepared sheet, List<OmrIssue> issues) {
            var job = jobs.findByIdForUpdate(callback.jobId()).orElse(null);
            if (!matches(job, callback)) return false;
            var registration = job.getRegistration();
            if (sheet == null) {
                if (registration.failAnalysis(job.getGeneration(), job.getSourceDigest())) {
                    registration.recordIssues(issues);
                }
                return job.fail();
            }
            boolean applied = registration.completeAnalysis(job.getGeneration(), job.getSourceDigest(),
                    sheet.document(), sheet.key(), sheet.digest());
            if (applied) registration.recordIssues(issues);
            job.complete();
            return applied;
        }
    }
}
