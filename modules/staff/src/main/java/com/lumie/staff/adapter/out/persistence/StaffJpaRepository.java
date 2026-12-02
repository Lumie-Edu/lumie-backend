package com.lumie.staff.adapter.out.persistence;

import com.lumie.staff.api.StaffSessionAccess.SessionAccess;
import com.lumie.staff.api.StaffService.TerminationCandidate;
import com.lumie.staff.domain.entity.Staff;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface StaffJpaRepository extends JpaRepository<Staff, Long>, JpaSpecificationExecutor<Staff> {
    Optional<Staff> findByUserId(Long userId);

    @Query("""
            SELECT new com.lumie.staff.api.StaffSessionAccess$SessionAccess(s.sessionGeneration)
              FROM Staff s WHERE s.userId = :accountId AND s.isActive = true
            """)
    Optional<SessionAccess> findSessionAccess(@Param("accountId") long accountId);

    @Query("SELECT s.id FROM Staff s WHERE s.userId = :userId AND s.isActive = true")
    Optional<Long> findActiveStaffIdByUserId(@Param("userId") Long userId);
    @Query("SELECT s.id FROM Staff s WHERE s.userId IN :userIds AND s.isActive = true ORDER BY s.id")
    List<Long> findActiveStaffIdsByUserIds(@Param("userIds") List<Long> userIds);

    @Query("""
            SELECT new com.lumie.staff.api.StaffService$TerminationCandidate(s.id, s.version, s.isActive)
              FROM Staff s WHERE s.userId = :accountId
            """)
    Optional<TerminationCandidate> findTerminationCandidate(@Param("accountId") long accountId);

    @Query("SELECT s.userId FROM Staff s WHERE s.id = :staffId")
    Optional<Long> findAccountIdByStaffId(@Param("staffId") long staffId);

    @Query("SELECT s.isActive FROM Staff s WHERE s.userId IN :accountIds")
    List<Boolean> findStaffActivationByAccountIds(@Param("accountIds") List<Long> accountIds);

    Optional<Staff> findByUserLoginId(String userLoginId);
    boolean existsByUserLoginId(String userLoginId);
    boolean existsByCanonicalPhone(String phone);
    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END FROM Staff s WHERE s.canonicalPhone = :phone AND s.id != :excludeId")
    boolean existsByCanonicalPhoneAndIdNot(@Param("phone") String phone, @Param("excludeId") Long excludeId);
    long countByIsActive(Boolean isActive);
    @Query("SELECT s.role, COUNT(s) FROM Staff s WHERE s.isActive = :isActive GROUP BY s.role")
    List<Object[]> countGroupedByRoleAndIsActive(@Param("isActive") Boolean isActive);
}
