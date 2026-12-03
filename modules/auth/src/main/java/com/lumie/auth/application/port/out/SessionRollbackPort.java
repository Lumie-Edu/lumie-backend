package com.lumie.auth.application.port.out;

/** Registers compensation for a session written outside the current transaction. */
public interface SessionRollbackPort {
    void afterRollback(Runnable cleanup);
}
