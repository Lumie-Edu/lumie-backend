package com.lumie.exam.adapter.out.persistence;

import com.lumie.common.tenant.RlsTenantTransactionBinder;
import com.lumie.exam.application.port.out.ExamTenantTransactionPort;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@RequiredArgsConstructor
public class SpringExamTenantTransactionAdapter implements ExamTenantTransactionPort {

    private final TransactionTemplate transactionTemplate;
    private final RlsTenantTransactionBinder tenantBinder;

    @Override
    public <T> T execute(Supplier<T> operation) {
        return transactionTemplate.execute(status -> {
            tenantBinder.bindRequiredTenantToCurrentTransaction();
            return operation.get();
        });
    }
}
