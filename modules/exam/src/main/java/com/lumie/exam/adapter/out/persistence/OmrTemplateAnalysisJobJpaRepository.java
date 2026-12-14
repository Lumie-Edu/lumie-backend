package com.lumie.exam.adapter.out.persistence;

import com.lumie.exam.domain.entity.OmrTemplateAnalysisJob;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
import java.util.List;
import java.time.Instant;

public interface OmrTemplateAnalysisJobJpaRepository extends JpaRepository<OmrTemplateAnalysisJob, Long> {
    Optional<OmrTemplateAnalysisJob> findByRegistrationIdAndIdempotencyKey(Long registrationId, String key);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from OmrTemplateAnalysisJob j where j.id = :id")
    Optional<OmrTemplateAnalysisJob> findByIdForUpdate(@Param("id") Long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from OmrTemplateAnalysisJob j where j.status = 'PENDING' and j.createdAt < :cutoff")
    List<OmrTemplateAnalysisJob> findStaleForUpdate(@Param("cutoff") Instant cutoff);
}
