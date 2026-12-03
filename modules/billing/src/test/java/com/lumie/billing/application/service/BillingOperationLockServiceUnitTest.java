package com.lumie.billing.application.service;

import com.lumie.billing.application.port.out.BillingOperationLockPort;
import com.lumie.billing.domain.exception.BillingErrorCode;
import com.lumie.billing.domain.exception.BillingException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class BillingOperationLockServiceUnitTest {

    @Mock private BillingOperationLockPort locks;
    @InjectMocks private BillingOperationLockService service;

    @Test
    void releasesLockAfterSuccessfulAction() {
        given(locks.tryAcquire(7L, "SUBSCRIBE", "key")).willReturn(true);

        String result = service.executeExclusively(7L, "SUBSCRIBE", "key", () -> "completed");

        assertThat(result).isEqualTo("completed");
        verify(locks).release(7L, "SUBSCRIBE");
    }

    @Test
    void rejectsDuplicateOperationWithoutReleasingAnotherCallersLock() {
        given(locks.tryAcquire(7L, "SUBSCRIBE", "key")).willReturn(false);

        assertThatThrownBy(() -> service.executeExclusively(7L, "SUBSCRIBE", "key", () -> "unreachable"))
                .isInstanceOf(BillingException.class)
                .satisfies(error -> assertThat(((BillingException) error).getErrorCode())
                        .isEqualTo(BillingErrorCode.OPERATION_IN_PROGRESS));
        verify(locks, never()).release(7L, "SUBSCRIBE");
    }
}
