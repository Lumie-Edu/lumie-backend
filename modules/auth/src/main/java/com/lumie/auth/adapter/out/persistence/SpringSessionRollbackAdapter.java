package com.lumie.auth.adapter.out.persistence;

import com.lumie.auth.application.port.out.SessionRollbackPort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class SpringSessionRollbackAdapter implements SessionRollbackPort {

    @Override
    public void afterRollback(Runnable cleanup) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    cleanup.run();
                }
            }
        });
    }
}
