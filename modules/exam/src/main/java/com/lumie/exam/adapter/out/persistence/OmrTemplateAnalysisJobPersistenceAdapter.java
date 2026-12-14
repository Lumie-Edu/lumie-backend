package com.lumie.exam.adapter.out.persistence;

import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import com.lumie.exam.domain.entity.OmrTemplateAnalysisJob;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.List;
import java.time.Instant;

@Repository
@RequiredArgsConstructor
public class OmrTemplateAnalysisJobPersistenceAdapter implements OmrTemplateAnalysisJobPersistencePort {
    private final OmrTemplateAnalysisJobJpaRepository repository;
    @Override public Optional<OmrTemplateAnalysisJob> findById(Long id) { return repository.findById(id); }
    @Override public Optional<OmrTemplateAnalysisJob> findByIdForUpdate(Long id) { return repository.findByIdForUpdate(id); }
    @Override public List<OmrTemplateAnalysisJob> findStaleForUpdate(Instant cutoff) { return repository.findStaleForUpdate(cutoff); }
    @Override public Optional<OmrTemplateAnalysisJob> findByRegistrationIdAndIdempotencyKey(Long id, String key) { return repository.findByRegistrationIdAndIdempotencyKey(id, key); }
    @Override public OmrTemplateAnalysisJob save(OmrTemplateAnalysisJob value) { return repository.save(value); }
}
