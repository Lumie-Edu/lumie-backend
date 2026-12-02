package com.lumie.staff.api;

import java.util.List;
import java.util.Optional;

public interface StaffService {

    Optional<StaffData> getStaff(String tenantSlug, Long staffId);

    Optional<StaffData> getStaffByUserId(String tenantSlug, Long userId);

    long countActiveStaff(String tenantSlug);

    /** Staff activation flags for existing profiles linked to these current-tenant accounts. */
    record TerminationCandidate(Long staffId, Long version, Boolean active) {}

    /** Current Staff state for an exact Auth account in the current tenant. */
    Optional<TerminationCandidate> findTerminationCandidate(long accountId);

    /** Account ID for an already authorized staff ID in the current tenant. */
    Optional<Long> findAccountIdByStaffId(long staffId);

    List<Boolean> findStaffActivationByAccountIds(List<Long> accountIds);

    /** Active staff IDs linked to the supplied accounts in the current tenant. */
    List<Long> findActiveStaffIdsByUserIds(List<Long> userIds);

    Optional<Long> findActiveStaffIdByUserId(String tenantSlug, Long userId);

    ValidateStaffResult validateStaff(String tenantSlug, Long staffId);

    StaffPermissionsData getStaffPermissions(String tenantSlug, Long staffId);

    StaffListData getAllStaff(String tenantSlug, int page, int size);

    record StaffData(
            Long id,
            Long userId,
            String userLoginId,
            String name,
            String phone,
            String email,
            boolean isActive,
            String employmentStatus,
            String createdAt,
            String updatedAt
    ) {}

    record ValidateStaffResult(
            boolean valid,
            String message,
            Long staffId
    ) {}

    record StaffPermissionsData(
            Long staffId,
            List<PermissionEntry> permissions
    ) {}

    record PermissionEntry(
            String permissionCode,
            String accessLevel
    ) {}

    record StaffListData(
            List<StaffData> staff,
            long totalCount,
            int page,
            int size
    ) {}
}
