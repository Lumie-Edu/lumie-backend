package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.port.out.OmrServicePort.HandwritingForm;
import com.lumie.exam.application.port.out.OmrServicePort.RegisteredForm;
import com.lumie.exam.application.port.out.OmrServicePort.RegisteredLayout;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrTemplateDocument.NameBox;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Resolves the confirmed source in the current tenant and opens storage outside the read transaction. */
@Service
@RequiredArgsConstructor
public class OmrGradingFormService {
    private final Reader reader;
    private final OmrStoragePort storage;

    public RegisteredLayout layout(Long examId) {
        return requireSource(examId).layout();
    }

    public byte[] reference(Long examId, String digest) {
        Source source = requireSource(examId);
        if (!source.layout().digest().equals(digest)) {
            throw new BusinessException(ExamErrorCode.OMR_IMAGE_NOT_FOUND);
        }
        return read(source);
    }

    public Optional<RegisteredForm> forManualGrading(Long examId) {
        return reader.resolve(examId).map(source -> new RegisteredForm(source.layout(), read(source)));
    }

    public HandwritingForm forHandwriting(Long examId) {
        Source source = requireSource(examId);
        return new HandwritingForm(new RegisteredForm(source.layout(), read(source)), source.nameBox());
    }

    private Source requireSource(Long examId) {
        return reader.resolve(examId)
                .orElseThrow(() -> new BusinessException(ExamErrorCode.OMR_FORM_REQUIRED));
    }

    private byte[] read(Source source) {
        byte[] bytes = storage.getObject(source.key());
        if (bytes.length == 0 || bytes.length > 5 * 1024 * 1024) {
            throw new BusinessException(ExamErrorCode.OMR_IMAGE_NOT_FOUND);
        }
        return bytes;
    }

    record Source(RegisteredLayout layout, String key, NameBox nameBox) {}

    @Component
    @RequiredArgsConstructor
    static class Reader {
        private final OmrTemplateRegistrationPersistencePort registrations;

        @Transactional(readOnly = true)
        public Optional<Source> resolve(Long examId) {
            return registrations.findByExamId(examId).map(form -> {
                if (!"CONFIRMED".equals(form.getStatus())) {
                    throw new BusinessException(ExamErrorCode.OMR_FORM_REQUIRED);
                }
                var document = form.getConfirmedDocument();
                var mapping = form.getConfirmedPhoneMapping();
                String digest = form.getConfirmedSourceDigest();
                String key = form.getConfirmedSourceKey();
                if (document == null || mapping == null || key == null
                        || digest == null || !digest.matches("[0-9a-f]{64}")) {
                    throw new BusinessException(ExamErrorCode.OMR_IMAGE_NOT_FOUND);
                }
                return new Source(new RegisteredLayout(document.width(), document.height(), document.cells(),
                        mapping.selectedPhoneColumns(), digest, document.requireCornerMarks()), key, document.nameBox());
            });
        }
    }
}
