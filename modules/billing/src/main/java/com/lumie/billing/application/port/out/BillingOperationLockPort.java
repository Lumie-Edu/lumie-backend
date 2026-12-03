package com.lumie.billing.application.port.out;

public interface BillingOperationLockPort {
    boolean tryAcquire(Long tenantId, String operationType, String idempotencyKey);
    void release(Long tenantId, String operationType);
    int deleteExpired();
}
