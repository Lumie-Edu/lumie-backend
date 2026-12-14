package com.lumie.exam.adapter.out.persistence;

import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface OmrTemplateRegistrationJpaRepository extends JpaRepository<OmrTemplateRegistration, Long> {
    boolean existsBySourceFormId(Long sourceFormId);
    Optional<OmrTemplateRegistration> findByIdAndExamIsNull(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from OmrTemplateRegistration t where t.id = :id and t.exam is null")
    Optional<OmrTemplateRegistration> lockLibraryForm(@Param("id") Long id);

    org.springframework.data.domain.Page<OmrTemplateRegistration> findByExamIsNull(org.springframework.data.domain.Pageable page);
    org.springframework.data.domain.Page<OmrTemplateRegistration> findByExamIsNullAndConfirmedSourceKeyIsNotNull(
            org.springframework.data.domain.Pageable page);

    Optional<OmrTemplateRegistration> findByExamId(Long examId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from OmrTemplateRegistration t where t.exam.id = :examId")
    Optional<OmrTemplateRegistration> findByExamIdForUpdate(@Param("examId") Long examId);
}
