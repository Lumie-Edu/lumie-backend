package com.lumie.ai.application.service;

import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
class SemanticReadTransactions {

    @Transactional
    public <T> T withAttemptLock(Supplier<T> action) {
        return action.get();
    }

    // Keep current authorization and the domain snapshot on the primary.
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public <T> T readSnapshot(Supplier<T> action) {
        return action.get();
    }
}
