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

import com.lumie.exam.api.ExamService.OmrQuestionInput;
import com.lumie.exam.api.ExamService.OmrPreviewItem;
import com.lumie.exam.domain.vo.OmrTemplateCell;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Resolves the confirmed source in the current tenant and opens storage outside the read transaction. */
@Service
@RequiredArgsConstructor
public class OmrGradingFormService {
    private final Reader reader;
    private final OmrStoragePort storage;

    public List<OmrQuestionInput> assignmentInput(Long examId, int count) {
        return reader.resolve(examId).map(source -> {
            var groups = answerGroups(source.layout());
            return IntStream.rangeClosed(1, count)
                    .mapToObj(number -> questionInput(number, groups.get(number))).toList();
        }).orElseGet(List::of);
    }

    private static Map<Integer, List<OmrTemplateCell>> answerGroups(RegisteredLayout layout) {
        return layout.cells().stream().filter(c -> c.question() != null)
                .collect(Collectors.groupingBy(OmrTemplateCell::question));
    }

    private static OmrQuestionInput questionInput(int number, List<OmrTemplateCell> cells) {
        if (cells == null || cells.isEmpty()) throw new BusinessException(ExamErrorCode.OMR_FORM_REQUIRED);
        if ("OBJECTIVE".equals(cells.getFirst().kind())) {
            var choices = cells.stream().map(OmrTemplateCell::value)
                    .sorted(Comparator.comparingInt(Integer::parseInt)).toList();
            return new OmrQuestionInput(number, "OBJECTIVE", choices, List.of());
        }
        var digits = List.of("ones", "tens", "hundreds").stream()
                .map(place -> cells.stream().filter(c -> place.equals(c.place()))
                        .map(OmrTemplateCell::value).sorted().toList())
                .filter(values -> !values.isEmpty()).toList();
        return new OmrQuestionInput(number, "NUMERIC", List.of(), digits);
    }

    public void validateAssignmentAnswers(Long examId, int count, Map<String, String> answers) {
        reader.resolve(examId).ifPresent(source -> {
            var groups = answerGroups(source.layout());
            if (answers == null || answers.size() != count) throw new BusinessException(ExamErrorCode.INVALID_ANSWER_DATA);
            for (int number = 1; number <= count; number++) {
                String value = answers.get(String.valueOf(number));
                if (value == null || !groups.containsKey(number)
                        || !OmrTemplateDocument.canMark(groups.get(number), value)) {
                    throw new BusinessException(ExamErrorCode.INVALID_ANSWER_DATA);
                }
            }
        });
    }

    static List<OmrPreviewItem> reviewItems(RegisteredLayout layout, int count, Map<String, String> answers) {
        if (answers == null || answers.size() != count) throw new BusinessException(ExamErrorCode.OMR_PHOTO_UNAVAILABLE);
        var groups = answerGroups(layout);
        List<OmrPreviewItem> items = new ArrayList<>();
        for (int number = 1; number <= count; number++) {
            String key = String.valueOf(number);
            String value = answers.get(key);
            if (!answers.containsKey(key) || !groups.containsKey(number)) {
                throw new BusinessException(ExamErrorCode.OMR_PHOTO_UNAVAILABLE);
            }
            boolean read = value != null && OmrTemplateDocument.canMark(groups.get(number), value);
            items.add(new OmrPreviewItem(number, read ? "READ" : "REVIEW", read ? value : null));
        }
        return items;
    }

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
