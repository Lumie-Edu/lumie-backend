package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.idempotency.IdempotencyConflictException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.event.OmrTemplateAnalysisRequestedEvent;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.domain.entity.OmrTemplateAnalysisJob;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.file.api.FileObjectKeyFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Accept a blank image outside a DB transaction, then atomically create its analysis job. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OmrTemplateService {
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final long MAX_PIXELS = 40_000_000L;
    private final OmrStoragePort storage;
    private final Tx tx;



    public BeginResult uploadLibraryForm(Long id, byte[] bytes, String requestKey) {
        return upload(id, bytes, requestKey);
    }

    private BeginResult upload(Long id, byte[] bytes, String requestKey) {
        if (id == null || id < 1 || requestKey == null || requestKey.isBlank() || requestKey.length() > 100) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        var sheet = prepareSheet(bytes);
        String tenant = TenantContextHolder.getRequiredTenant();
        tx.requireLibraryForm(id);
        String mime = sheet.mime();
        String digest = sha256(sheet.bytes());
        String objectKey = FileObjectKeyFactory.file(TenantContextHolder.toStorageTenantId(tenant),
                "omr/library/" + id, UUID.randomUUID(), "image" + (mime.equals("image/png") ? ".png" : ".jpg"));
        try {
            storage.putObject(objectKey, sheet.bytes(), mime);
            BeginResult result = tx.beginLibraryForm(id, objectKey, digest, tenant, requestKey);
            if (!result.created()) cleanup(objectKey);
            return result;
        } catch (RuntimeException exception) {
            cleanup(objectKey);
            throw exception;
        }
    }

    private void cleanup(String key) {
        try { storage.deleteObjects(List.of(key)); }
        catch (RuntimeException exception) { log.warn("Unable to clean up a blank OMR source", exception); }
    }

    private static OmrPrintSheet prepareSheet(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new BusinessException(ExamErrorCode.INVALID_OMR_IMAGE);
        }
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new BusinessException(ExamErrorCode.INVALID_OMR_IMAGE);
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!"JPEG".equalsIgnoreCase(format) && !"PNG".equalsIgnoreCase(format)) {
                    throw new BusinessException(ExamErrorCode.INVALID_OMR_IMAGE);
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 32768 || height > 32768 || (long) width * height > MAX_PIXELS) {
                    throw new BusinessException(ExamErrorCode.INVALID_OMR_IMAGE);
                }
                reader.read(0); // Validate the raster before publishing the original for analysis.
                return new OmrPrintSheet(bytes, "PNG".equalsIgnoreCase(format) ? "image/png" : "image/jpeg");
            } finally { reader.dispose(); }
        } catch (IOException exception) {
            throw new BusinessException(ExamErrorCode.INVALID_OMR_IMAGE);
        }
    }

    static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256 unavailable", exception); }
    }

    public record BeginResult(Long jobId, boolean created) {}

    @Component
    @RequiredArgsConstructor
    static class Tx {
        private final OmrTemplateRegistrationPersistencePort registrations;
        private final OmrTemplateAnalysisJobPersistencePort jobs;
        private final ApplicationEventPublisher events;



        @Transactional(readOnly = true)
        public void requireLibraryForm(Long id) {
            if (registrations.findLibraryForm(id).isEmpty()) {
                throw new BusinessException(ExamErrorCode.TEMPLATE_NOT_FOUND);
            }
        }

        @Transactional
        public BeginResult beginLibraryForm(Long id, String sourceKey, String digest, String tenant, String requestKey) {
            var template = registrations.lockLibraryForm(id)
                    .orElseThrow(() -> new BusinessException(ExamErrorCode.TEMPLATE_NOT_FOUND));
            return enqueue(template, sourceKey, digest, tenant, requestKey);
        }



        private BeginResult enqueue(OmrTemplateRegistration registration, String sourceKey,
                                   String digest, String tenant, String requestKey) {
            var existing = jobs.findByRegistrationIdAndIdempotencyKey(registration.getId(), requestKey);
            if (existing.isPresent()) {
                if (!existing.get().getSourceDigest().equals(digest)) throw new IdempotencyConflictException(requestKey);
                return new BeginResult(existing.get().getId(), false);
            }
            long generation = registration.beginAnalysis(sourceKey, digest);
            var job = jobs.save(OmrTemplateAnalysisJob.create(registration, tenant, generation, sourceKey, digest, requestKey));
            events.publishEvent(new OmrTemplateAnalysisRequestedEvent(job.getId(), job.getId(), tenant, digest));
            return new BeginResult(job.getId(), true);
        }
    }
}
