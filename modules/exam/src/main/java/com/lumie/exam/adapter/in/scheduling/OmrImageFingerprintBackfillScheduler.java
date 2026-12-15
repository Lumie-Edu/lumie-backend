package com.lumie.exam.adapter.in.scheduling;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.service.OmrImageFingerprintBackfillService;
import com.lumie.tenant.api.TenantService;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Gradually fingerprints existing OMR images in the developer's Golden tenant. */
@Slf4j
@Component
@RequiredArgsConstructor
public class OmrImageFingerprintBackfillScheduler {

    private static final String GOLDEN_REVIEW_TENANT = "joossameng";
    private static final int BATCH_SIZE = 250;

    private final TenantService tenantService;
    private final OmrImageFingerprintBackfillService backfillService;
    private final AtomicBoolean complete = new AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicLong afterId = new java.util.concurrent.atomic.AtomicLong();

    @Scheduled(fixedDelay = 15_000, initialDelay = 10_000)
    @SchedulerLock(name = "omr-image-fingerprint-backfill", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1S")
    public void backfillGoldenReviewImages() {
        if (complete.get()) return;
        var tenant = tenantService.getTenantBySlug(GOLDEN_REVIEW_TENANT).orElse(null);
        if (tenant == null) {
            log.warn("Golden OMR fingerprint backfill skipped: source tenant was not found");
            return;
        }
        try {
            var result = TenantContextHolder.withinContext(tenant.slug(), tenant.id(),
                    () -> backfillService.backfillBatch(afterId.get(), BATCH_SIZE));
            if (result.remaining() == 0) {
                complete.set(true);
                log.info("Golden OMR image fingerprint backfill completed");
            } else if (result.lastScannedId() == null) {
                // Retry any failed objects only after the rest of the tenant has been scanned.
                afterId.set(0);
            } else {
                afterId.set(result.lastScannedId());
            }
        } catch (RuntimeException exception) {
            log.error("Golden OMR image fingerprint backfill batch failed", exception);
        }
    }
}
