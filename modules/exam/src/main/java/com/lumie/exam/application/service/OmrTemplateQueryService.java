package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import com.lumie.exam.domain.vo.OmrIssue;
import java.util.List;
import com.lumie.exam.domain.vo.OmrTemplateMapping;
import com.lumie.file.api.FileService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read tenant-scoped state and serve original images through the authenticated API. */
@Service
@RequiredArgsConstructor
public class OmrTemplateQueryService {
    private final Reader reader;
    private final OmrStoragePort storage;
    private final FileService files;

    public TemplateView get(Long examId) {
        var snapshot = reader.get(examId);
        return new TemplateView(snapshot.version(), snapshot.status(), snapshot.draftDocument(),
                snapshot.confirmedDocument(), snapshot.confirmedPhoneMapping(),
                imagePath(examId, snapshot.draftKey(), "draft", snapshot.version()),
                imagePath(examId, snapshot.confirmedKey(), "confirmed", snapshot.version()), snapshot.sourceFormName(), List.of());
    }

    private String imagePath(Long examId, String key, String variant, Long version) {
        if (key == null) return null;
        if (key.contains("/omr/library/")) {
            return "/api/v1/exams/" + examId + "/omr-template/image/" + variant + "?v=" + version;
        }
        var existing = files.findOmrTemplateFileId(examId, key);
        if (existing.isPresent()) return "/v1/files/" + existing.get() + "/download";
        // Older registrations stored only the object key. Read outside the DB
        // transaction; the writer rechecks and locks the tenant-scoped registration.
        byte[] bytes = storage.getObject(key);
        String contentType = key.endsWith(".png") ? "image/png" : "image/jpeg";
        var id = reader.ensureImageMetadata(examId, key, contentType, bytes.length);
        return "/v1/files/" + id + "/download";
    }

    public Image image(Long examId, boolean confirmed) {
        var snapshot = reader.get(examId);
        return readImage(confirmed ? snapshot.confirmedKey() : snapshot.draftKey());
    }

    public Image readImage(String key) {
        if (key == null) throw new BusinessException(ExamErrorCode.OMR_IMAGE_NOT_FOUND);
        return new Image(storage.getObject(key), key.endsWith(".png") ? "image/png" : "image/jpeg");
    }

    public record Image(byte[] bytes, String contentType) {}

    public record TemplateView(Long version, String status, OmrTemplateDocument draftDocument,
                               OmrTemplateDocument confirmedDocument, OmrTemplateMapping confirmedPhoneMapping,
                               String draftImageUrl, String confirmedImageUrl, String sourceFormName, List<OmrIssue> issues) {}

    record Snapshot(Long version, String status, OmrTemplateDocument draftDocument,
                    OmrTemplateDocument confirmedDocument, OmrTemplateMapping confirmedPhoneMapping,
                    String draftKey, String confirmedKey, String sourceFormName) {}

    @Component
    @RequiredArgsConstructor
    static class Reader {
        private final OmrTemplateRegistrationPersistencePort registrations;
        private final FileService files;

        @Transactional
        public java.util.UUID ensureImageMetadata(Long examId, String key, String contentType, long size) {
            var registration = registrations.findByExamIdForUpdate(examId)
                    .orElseThrow(() -> new BusinessException(ExamErrorCode.TEMPLATE_NOT_FOUND));
            if (!java.util.Objects.equals(key, registration.getDraftSourceKey())
                    && !java.util.Objects.equals(key, registration.getConfirmedSourceKey())) {
                throw new BusinessException(ExamErrorCode.OMR_IMAGE_NOT_FOUND);
            }
            return files.registerOmrTemplateFile(examId, key, contentType, size);
        }

        @Transactional(readOnly = true)
        public Snapshot get(Long examId) {
            var value = registrations.findByExamId(examId)
                    .orElseThrow(() -> new BusinessException(ExamErrorCode.TEMPLATE_NOT_FOUND));
            return new Snapshot(value.getVersion(), value.getStatus(), value.getDraftDocument(),
                    value.getConfirmedDocument(), value.getConfirmedPhoneMapping(),
                    value.getDraftSourceKey(), value.getConfirmedSourceKey(), value.getSourceFormName());
        }
    }
}
