package com.lumie.billing.adapter.in.scheduling;

import com.lumie.billing.application.port.out.BillingOperationLockPort;
import com.lumie.billing.application.service.BillingOperationLockService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cleanup scheduler for stale billing operation lock rows.
 *
 * <p>Runs every 5 minutes and deletes rows older than 15 minutes. This is a
 * defense-in-depth backstop against crashes that leave a lock row without a
 * corresponding {@code DELETE} from {@link BillingOperationLockService}.
 *
 * <p>{@link SchedulerLock} ensures only one pod executes the cleanup at a time
 * in a multi-pod deployment.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BillingOperationLockCleanupScheduler {

    private final BillingOperationLockPort locks;

    @Scheduled(fixedDelayString = "PT5M")
    @SchedulerLock(name = "billing-operation-lock-cleanup",
                   lockAtMostFor = "PT2M", lockAtLeastFor = "PT30S")
    public void cleanupStaleOperations() {
        int deleted = locks.deleteExpired();
        if (deleted > 0) {
            log.warn("Cleaned up {} stale billing operation lock(s)", deleted);
        }
    }
}
