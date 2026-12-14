package com.lumie.exam.application.port.out;

import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import java.util.Optional;

public interface OmrTemplateRegistrationPersistencePort {
    Optional<OmrTemplateRegistration> findLibraryForm(Long id);
    Optional<OmrTemplateRegistration> lockLibraryForm(Long id);
    com.lumie.common.paging.PageResult<OmrTemplateRegistration> listLibraryForms(
            com.lumie.common.paging.PageQuery page, boolean confirmedOnly);

    Optional<OmrTemplateRegistration> findByExamId(Long examId);
    Optional<OmrTemplateRegistration> findByExamIdForUpdate(Long examId);
    OmrTemplateRegistration save(OmrTemplateRegistration registration);
    void delete(OmrTemplateRegistration registration);
    boolean existsBySourceFormId(Long sourceFormId);
}
