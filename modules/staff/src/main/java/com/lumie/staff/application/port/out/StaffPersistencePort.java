package com.lumie.staff.application.port.out;

import com.lumie.staff.api.StaffSessionAccess.SessionAccess;
import com.lumie.staff.api.StaffService.TerminationCandidate;
import com.lumie.staff.domain.entity.Staff;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

import java.util.List;
import java.util.Optional;

public interface StaffPersistencePort {
    Optional<Staff> findById(Long id);
    Optional<Staff> findByUserId(Long userId);
    Optional<TerminationCandidate> findTerminationCandidate(long accountId);
    Optional<Long> findAccountIdByStaffId(long staffId);

    List<Boolean> findStaffActivationByAccountIds(List<Long> accountIds);
    List<Long> findActiveStaffIdsByUserIds(List<Long> userIds);
    Optional<SessionAccess> findSessionAccess(long accountId);

    Optional<Long> findActiveStaffIdByUserId(Long userId);
    Optional<Staff> findByUserLoginId(String userLoginId);
    boolean existsByUserLoginId(String userLoginId);
    boolean existsByCanonicalPhone(String phone);
    boolean existsByCanonicalPhoneAndIdNot(String phone, Long excludeId);
    long countByIsActive(Boolean isActive);
    List<Object[]> countGroupedByRoleAndIsActive(Boolean isActive);
    default List<Object[]> countActiveGroupedByRole() {
        return countGroupedByRoleAndIsActive(true);
    }
    PageResult<Staff> search(Boolean isActive, String search, PageQuery pageable);
    PageResult<Staff> searchExcludingUserId(Boolean isActive, String search, Long excludedUserId, PageQuery pageable);
    Staff save(Staff staff);
    void delete(Staff staff);
}
