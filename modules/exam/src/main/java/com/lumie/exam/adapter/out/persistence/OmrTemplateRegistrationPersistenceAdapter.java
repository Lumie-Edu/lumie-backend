package com.lumie.exam.adapter.out.persistence;

import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class OmrTemplateRegistrationPersistenceAdapter implements OmrTemplateRegistrationPersistencePort {
    private final OmrTemplateRegistrationJpaRepository repository;
    @Override
    public Optional<OmrTemplateRegistration> findLibraryForm(Long id) {
        return repository.findByIdAndExamIsNull(id);
    }

    @Override
    public Optional<OmrTemplateRegistration> lockLibraryForm(Long id) {
        return repository.lockLibraryForm(id);
    }

    @Override
    public com.lumie.common.paging.PageResult<OmrTemplateRegistration> listLibraryForms(
            com.lumie.common.paging.PageQuery page, boolean confirmedOnly) {
        var pageable = com.lumie.common.adapter.paging.SpringPaging.toPageable(page);
        return com.lumie.common.adapter.paging.SpringPaging.from(confirmedOnly
                ? repository.findByExamIsNullAndConfirmedSourceKeyIsNotNull(pageable)
                : repository.findByExamIsNull(pageable));
    }

    @Override public Optional<OmrTemplateRegistration> findByExamId(Long id) { return repository.findByExamId(id); }
    @Override public Optional<OmrTemplateRegistration> findByExamIdForUpdate(Long id) { return repository.findByExamIdForUpdate(id); }
    @Override public OmrTemplateRegistration save(OmrTemplateRegistration value) { return repository.save(value); }
    @Override public void delete(OmrTemplateRegistration value) { repository.delete(value); }
    @Override public boolean existsBySourceFormId(Long id) { return repository.existsBySourceFormId(id); }
}
