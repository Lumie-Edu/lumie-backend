package com.lumie.exam.application.service;

import com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback;
import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import com.lumie.exam.application.port.out.OmrStoragePort;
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
import java.io.UncheckedIOException;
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

    public boolean process(OmrTemplateAnalysisCallback callback) {
        if (callback == null || callback.jobId() == null || callback.examId() == null
                || callback.schemaVersion() != 1 || callback.success() == null) return false;
        if (!callback.success()) return tx.apply(callback, null);
        var draft = callback.draft();
        if (draft == null) return false;
        // Older workers already received pre-marked sheets.
        if (!Boolean.FALSE.equals(draft.reuseCornerMarks())) return tx.apply(callback, null);
        var source = tx.source(callback);
        if (source == null) return false;
        byte[] raw = storage.getObject(source.key());
        if (!OmrTemplateService.sha256(raw).equals(callback.sourceDigest())) {
            throw new IllegalStateException("OMR source digest mismatch");
        }
        OmrPrintSheet.Rendered rendered;
        try {
            rendered = OmrPrintSheet.render(ImageIO.read(new ByteArrayInputStream(raw)),
                    source.key().endsWith(".png"), draft.toDocument());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        var image = rendered.image();
        String key = FileObjectKeyFactory.file(TenantContextHolder.toStorageTenantId(callback.tenantSlug()),
                "omr/library/" + source.formId(), UUID.randomUUID(),
                image.mime().equals("image/png") ? "image.png" : "image.jpg");
        var sheet = new Prepared(key, OmrTemplateService.sha256(image.bytes()), rendered.document());
        storage.putObject(key, image.bytes(), image.mime());
        boolean applied = false;
        try {
            applied = tx.apply(callback, sheet);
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
        public boolean apply(OmrTemplateAnalysisCallback callback, Prepared sheet) {
            var job = jobs.findByIdForUpdate(callback.jobId()).orElse(null);
            if (!matches(job, callback)) return false;
            var registration = job.getRegistration();
            if (!callback.success()) {
                registration.failAnalysis(job.getGeneration(), job.getSourceDigest());
                return job.fail();
            }
            boolean applied = sheet == null
                    ? registration.completeAnalysis(job.getGeneration(), job.getSourceDigest(), callback.draft().toDocument())
                    : registration.completeAnalysis(job.getGeneration(), job.getSourceDigest(), sheet.document(),
                            sheet.key(), sheet.digest());
            job.complete();
            return applied;
        }
    }
}
