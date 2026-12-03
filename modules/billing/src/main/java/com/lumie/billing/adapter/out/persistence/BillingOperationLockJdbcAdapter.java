package com.lumie.billing.adapter.out.persistence;

import com.lumie.billing.application.port.out.BillingOperationLockPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class BillingOperationLockJdbcAdapter implements BillingOperationLockPort {

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate requiresNewTx;

    public BillingOperationLockJdbcAdapter(JdbcTemplate jdbcTemplate, PlatformTransactionManager txManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public boolean tryAcquire(Long tenantId, String operationType, String idempotencyKey) {
        Integer inserted = requiresNewTx.execute(status -> jdbcTemplate.update(
                """
                INSERT INTO public.billing_operation_locks (tenant_id, operation_type, idempotency_key)
                VALUES (?, ?, ?)
                ON CONFLICT DO NOTHING
                """, tenantId, operationType, idempotencyKey));
        return inserted != null && inserted > 0;
    }

    @Override
    public void release(Long tenantId, String operationType) {
        requiresNewTx.executeWithoutResult(status -> jdbcTemplate.update(
                "DELETE FROM public.billing_operation_locks WHERE tenant_id = ? AND operation_type = ?",
                tenantId, operationType));
    }

    @Override
    public int deleteExpired() {
        return jdbcTemplate.update(
                "DELETE FROM public.billing_operation_locks WHERE acquired_at < now() - INTERVAL '15 minutes'");
    }
}
