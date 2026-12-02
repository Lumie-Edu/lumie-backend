package com.lumie.staff.api;

public interface StaffTerminationService {
    /** Apply Staff's termination policy to the exact, unchanged preview target. */
    boolean terminateConfirmed(long staffId, long accountId, long expectedVersion);
}
