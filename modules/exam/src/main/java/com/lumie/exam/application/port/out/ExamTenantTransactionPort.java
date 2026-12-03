package com.lumie.exam.application.port.out;

import java.util.function.Supplier;

public interface ExamTenantTransactionPort {
    <T> T execute(Supplier<T> operation);
}
