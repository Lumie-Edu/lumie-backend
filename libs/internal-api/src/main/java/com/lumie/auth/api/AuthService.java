package com.lumie.auth.api;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface AuthService {

    CreateUserResult createUser(String name, String phone, String role, Long tenantId);

    DeleteUserResult deleteUser(Long userId);

    ResetPasswordResult resetPassword(Long userId);

    ChangeLoginIdResult changeLoginId(Long userId, String newLoginId);

    boolean updateIdentity(Long userId, String name, String phone, String email);

    /**
     * Batch lookup of avatar seeds keyed by user ID. Users without an
     * avatar seed are simply omitted from the returned map.
     */
    Map<Long, String> getAvatarSeeds(Collection<Long> userIds);

    /** Existing tenant users only; absent IDs are omitted from the result. */
    Map<Long, String> getUserRoles(Collection<Long> userIds);

    /** Fresh tenant-scoped role only when the account exists and is enabled. */
    Optional<String> getActiveUserRole(Long userId);

    /**
     * Stored display name for a previously authorized account ID in the current tenant.
     * An existing disabled account still has a name.
     */
    Optional<String> getUserDisplayName(Long userId);

    /** Tenant-scoped batch lookup for already authorized account IDs. Missing IDs are omitted. */
    Map<Long, String> getUserDisplayNames(Collection<Long> userIds);

    /** Exact, case-insensitive display name matches in the current tenant, ordered by account ID. */
    List<NamedAccount> findAccountsByDisplayName(String name, int limit);

    /** Exact display-name account IDs regardless of account activation. */
    List<Long> findAccountIdsByDisplayName(String name, int limit);

    /** Active account IDs for an exact display name in the current tenant. */
    List<Long> findActiveAccountIdsByDisplayName(String name, int limit);

    /** Exact canonical phone matches for the current tenant, regardless of role or account state. */
    List<AccountPhoneLink> findAccountLinksByPhones(Collection<String> canonicalPhones);

    Map<Long, ReportContact> reportContacts(Collection<Long> accountIds);

    record ReportContact(String name, String phone) {
        @Override public String toString() { return "ReportContact[redacted]"; }
    }

    record AccountPhoneLink(long accountId, String phone) {
        @Override public String toString() { return "AccountPhoneLink[accountId=" + accountId + "]"; }
    }
    record NamedAccount(Long userId, String name) {}

    default Optional<TenantOwnerData> getTenantOwner() {
        return Optional.empty();
    }

    record TenantOwnerData(Long userId, String userLoginId, String name, String phone,
                           String email, String avatarSeed, java.time.Instant createdAt,
                           java.time.Instant updatedAt) {}

    record CreateUserResult(
            boolean success,
            String message,
            Long userId,
            String userLoginId
    ) {}

    record DeleteUserResult(
            boolean success,
            String message
    ) {}

    record ResetPasswordResult(
            boolean success,
            String message
    ) {}

    record ChangeLoginIdResult(
            boolean success,
            String message,
            String newLoginId
    ) {}
}
