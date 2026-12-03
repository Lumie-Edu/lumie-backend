package com.lumie.billing.adapter.in.scheduling;

import com.lumie.billing.application.port.out.BillingOperationLockPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class BillingOperationLockCleanupSchedulerTest {

    @Mock private BillingOperationLockPort locks;
    @InjectMocks private BillingOperationLockCleanupScheduler scheduler;

    @Test
    void cleanupHandlesBothEmptyAndExpiredLockSets() {
        given(locks.deleteExpired()).willReturn(0, 2);

        scheduler.cleanupStaleOperations();
        scheduler.cleanupStaleOperations();

        verify(locks, org.mockito.Mockito.times(2)).deleteExpired();
    }
}
