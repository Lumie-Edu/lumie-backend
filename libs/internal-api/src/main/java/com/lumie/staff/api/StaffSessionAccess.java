package com.lumie.staff.api;

import java.util.Optional;
import java.util.UUID;

public interface StaffSessionAccess {

    /** Current session generation for an active employee in the current tenant. */
    Optional<SessionAccess> findSessionAccess(long accountId);

    record SessionAccess(UUID generation) {}
}
