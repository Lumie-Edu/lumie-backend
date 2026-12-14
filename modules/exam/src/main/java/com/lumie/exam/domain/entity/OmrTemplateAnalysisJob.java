package com.lumie.exam.domain.entity;

import com.lumie.common.domain.TenantScopedEntity;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** One immutable-source analysis attempt, separate from student grading jobs. */
@Entity
@Table(name = "omr_template_analysis_jobs")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OmrTemplateAnalysisJob extends TenantScopedEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "registration_id", nullable = false)
    private OmrTemplateRegistration registration;

    @Column(name = "tenant_slug", nullable = false, length = 100)
    private String tenantSlug;

    @Column(name = "generation", nullable = false)
    private long generation;

    @Column(name = "source_key", nullable = false, length = 500)
    private String sourceKey;

    @Column(name = "source_digest", nullable = false, length = 64)
    private String sourceDigest;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    public static OmrTemplateAnalysisJob create(OmrTemplateRegistration registration, String tenantSlug,
                                                 long generation, String sourceKey, String sourceDigest,
                                                 String idempotencyKey) {
        if (registration == null || tenantSlug == null || tenantSlug.isBlank() || tenantSlug.length() > 100
                || generation < 1 || sourceKey == null || sourceKey.isBlank() || sourceKey.length() > 500
                || sourceDigest == null || !sourceDigest.matches("[0-9a-f]{64}")
                || idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 100) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
        }
        OmrTemplateAnalysisJob job = new OmrTemplateAnalysisJob();
        job.registration = registration;
        job.tenantSlug = tenantSlug;
        job.generation = generation;
        job.sourceKey = sourceKey;
        job.sourceDigest = sourceDigest;
        job.status = "PENDING";
        job.idempotencyKey = idempotencyKey;
        return job;
    }

    // The worker echoes the original examId field. Library jobs use their job ID as the correlation value.
    public Long callbackCorrelationId() {
        var exam = registration.getExam();
        return exam == null ? id : exam.getId();
    }

    public boolean complete() { return transition("COMPLETED"); }
    public boolean fail() { return transition("FAILED"); }

    private boolean transition(String terminalStatus) {
        if (!"PENDING".equals(status)) return false;
        status = terminalStatus;
        return true;
    }
}
