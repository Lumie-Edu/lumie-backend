package com.lumie.exam.application.port.out;

import com.lumie.exam.domain.entity.OmrTemplateAnalysisJob;
import java.util.Optional;
import java.util.List;
import java.time.Instant;

public interface OmrTemplateAnalysisJobPersistencePort {
    Optional<OmrTemplateAnalysisJob> findById(Long id);
    Optional<OmrTemplateAnalysisJob> findByIdForUpdate(Long id);
    List<OmrTemplateAnalysisJob> findStaleForUpdate(Instant cutoff);
    Optional<OmrTemplateAnalysisJob> findByRegistrationIdAndIdempotencyKey(Long registrationId, String key);
    OmrTemplateAnalysisJob save(OmrTemplateAnalysisJob job);
}
