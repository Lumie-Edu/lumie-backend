package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.exam.application.dto.request.CreateExamRequest;
import com.lumie.exam.application.dto.response.ExamResponse;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class OmrFormLibraryService {
    private final OmrTemplateRegistrationPersistencePort forms;
    private final ExamCommandService exams;
    private final ExamPersistencePort examPersistence;

    @Transactional
    public Summary create(String name) {
        return Summary.from(forms.save(OmrTemplateRegistration.createLibraryForm(name)));
    }

    @Transactional(readOnly = true)
    public PageResult<Summary> list(PageQuery page, boolean confirmedOnly) {
        var result = forms.listLibraryForms(page, confirmedOnly);
        return PageResult.of(result.items().stream().map(Summary::from).toList(), page, result.total());
    }

    @Transactional(readOnly = true)
    public OmrTemplateQueryService.TemplateView detail(Long id) {
        var form = read(id);
        String base = "/api/v1/omr-templates/" + id + "/image/";
        String version = "?v=" + form.getVersion();
        return new OmrTemplateQueryService.TemplateView(form.getVersion(), form.getStatus(), form.getDraftDocument(),
                form.getConfirmedDocument(), form.getConfirmedPhoneMapping(),
                form.getDraftSourceKey() == null ? null : base + "draft" + version,
                form.getConfirmedSourceKey() == null ? null : base + "confirmed" + version, form.getName(),
                form.getValidationIssues() == null ? List.of() : form.getValidationIssues());
    }

    @Transactional(readOnly = true)
    public String imageKey(Long id, boolean confirmed) {
        var form = read(id);
        return confirmed ? form.getConfirmedSourceKey() : form.getDraftSourceKey();
    }



    @Transactional
    public void delete(Long id, Long version) {
        var form = lockVersion(id, version);
        if (forms.existsBySourceFormId(id)) {
            throw new BusinessException(ExamErrorCode.OMR_FORM_IN_USE);
        }
        forms.delete(form);
    }



    public record Draft(String key, String digest, OmrTemplateDocument document) {}

    @Transactional(readOnly = true)
    public Draft preview(Long id, Long version, OmrTemplateDocument edits) {
        var form = read(id);
        // A repeated request must reach the atomic idempotency gate for replay.
        if (!Objects.equals(version, form.getVersion()) || !"DRAFT".equals(form.getStatus())) return null;
        return new Draft(form.getDraftSourceKey(), form.getDraftSourceDigest(), form.editedDraft(edits));
    }

    @Transactional
    public void confirm(Long id, Long version, OmrTemplateDocument document, List<Integer> phoneColumns) {
        var form = lockVersion(id, version);
        form.updateDraft(document);
        form.confirm(phoneColumns);
    }

    @Transactional
    public ExamResponse createExam(Long id, Long version, CreateExamRequest request) {
        var form = lockVersion(id, version);
        var created = exams.createExam(request);
        var exam = examPersistence.findById(created.id())
                .orElseThrow(() -> new BusinessException(ExamErrorCode.EXAM_NOT_FOUND));
        forms.save(form.copyForExam(exam));
        return created;
    }

    private OmrTemplateRegistration read(Long id) {
        return forms.findLibraryForm(id).orElseThrow(() -> new BusinessException(ExamErrorCode.TEMPLATE_NOT_FOUND));
    }

    private OmrTemplateRegistration lockVersion(Long id, Long version) {
        var form = forms.lockLibraryForm(id)
                .orElseThrow(() -> new BusinessException(ExamErrorCode.TEMPLATE_NOT_FOUND));
        if (!Objects.equals(version, form.getVersion())) {
            throw new BusinessException(CommonErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
        return form;
    }

    public record Summary(Long id, Long version, String name, String status, Integer questionCount) {
        static Summary from(OmrTemplateRegistration form) {
            var layout = form.getConfirmedDocument();
            return new Summary(form.getId(), form.getVersion(), form.getName(), form.getStatus(),
                    layout == null ? null : layout.questionCount());
        }
    }
}
