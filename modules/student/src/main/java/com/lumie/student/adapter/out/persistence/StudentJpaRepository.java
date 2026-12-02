package com.lumie.student.adapter.out.persistence;

import com.lumie.student.api.StudentService.StudentAccountLink;
import com.lumie.student.domain.entity.Student;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

interface StudentJpaRepository extends JpaRepository<Student, Long>, JpaSpecificationExecutor<Student> {

    Optional<Student> findByUserId(Long userId);

    List<Student> findByUserIdIn(Collection<Long> userIds);

    Optional<Student> findByUserLoginId(String userLoginId);

    Optional<Student> findByCanonicalPhone(String phone);

    Page<Student> findByIsActive(Boolean isActive, Pageable pageable);

    @Query("""
            SELECT new com.lumie.student.api.StudentService$StudentAccountLink(s.id, s.userId)
              FROM Student s WHERE s.id IN :studentIds
            """)
    List<StudentAccountLink> findAccountLinksByStudentIds(@Param("studentIds") List<Long> studentIds);

    @Query("SELECT s.id AS studentId, s.userId AS userId FROM Student s WHERE s.isActive = true ORDER BY s.id")
    List<ActiveIdentityRow> findActiveAssistantIdentities(Pageable pageable);

    @Query(value = """
            SELECT s.id AS studentId, s.userId AS userId FROM Student s
            WHERE s.isActive = true ORDER BY s.id
            """, countQuery = "SELECT count(s.id) FROM Student s WHERE s.isActive = true")
    Page<ActiveIdentityRow> pageActiveAssistantIdentities(Pageable pageable);

    @Query("""
            SELECT s.id AS studentId, s.userId AS userId FROM Student s
            WHERE s.isActive = true AND s.id IN :studentIds ORDER BY s.id
            """)
    List<ActiveIdentityRow> findActiveAssistantIdentitiesByStudentIds(@Param("studentIds") List<Long> studentIds);

    @Query("SELECT s.id FROM Student s WHERE s.userId IN :accountIds ORDER BY s.id")
    List<Long> findStudentIdsByAccountIds(@Param("accountIds") List<Long> accountIds, Pageable pageable);

    @Query("SELECT s.userId FROM Student s WHERE s.userId IN :accountIds")
    List<Long> findRegisteredAccountIds(@Param("accountIds") List<Long> accountIds);

    @Query("SELECT s.id FROM Student s WHERE s.isActive = true AND s.userId IN :accountIds ORDER BY s.id")
    List<Long> findActiveStudentIdsByAccountIds(@Param("accountIds") List<Long> accountIds, Pageable pageable);

    @Query(value = """
            SELECT id FROM students WHERE id = :studentId AND user_id = :accountId AND is_active = true FOR SHARE
            """, nativeQuery = true)
    Optional<Long> lockActiveStudentAccountLink(@Param("studentId") long studentId, @Param("accountId") long accountId);

    @Query("""
            SELECT s.id AS studentId, s.userId AS userId FROM Student s
            WHERE s.isActive = true AND s.userId IN :accountIds
              AND (:restricted = false OR s.id IN :studentIds)
            ORDER BY s.id
            """)
    List<ActiveIdentityRow> findActiveAssistantIdentitiesByAccountIds(
            @Param("accountIds") List<Long> accountIds, @Param("restricted") boolean restricted,
            @Param("studentIds") List<Long> studentIds, Pageable pageable);

    @Query("""
            SELECT s.id AS studentId, s.userId AS userId FROM Student s
            WHERE s.id = :studentId AND s.isActive = true
            """)
    Optional<ActiveIdentityRow> findActiveAssistantIdentity(@Param("studentId") Long studentId);

    interface ActiveIdentityRow {
        Long getStudentId();
        Long getUserId();
    }

    @Query(value = "SELECT covered_from FROM student_withdrawal_capture WHERE singleton", nativeQuery = true)
    Instant withdrawalCaptureStartedAt();

    @Query(value = """
            SELECT student.id AS "studentId", student.user_id AS "userId",
                   withdrawal.withdrawn_at AS "withdrawnAt"
            FROM student_withdrawals withdrawal
            JOIN students student ON student.id = withdrawal.student_id AND student.tenant_id = withdrawal.tenant_id
            WHERE withdrawal.tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::bigint
              AND withdrawal.withdrawn_at >= :from AND withdrawal.withdrawn_at <= :through
            ORDER BY withdrawal.withdrawn_at, withdrawal.id
            LIMIT :limit
            """, nativeQuery = true)
    List<WithdrawalRow> findWithdrawals(@Param("from") Instant from, @Param("through") Instant through,
                                        @Param("limit") int limit);

    interface WithdrawalRow {
        Long getStudentId();
        Long getUserId();
        Instant getWithdrawnAt();
    }

    long countByIsActive(Boolean isActive);

    long countByCreatedAtBetween(Instant from, Instant to);

    long countByCreatedAtBefore(Instant cutoff);

    @Query(value = """
            SELECT to_char(date_trunc('month', s.created_at), 'YYYY-MM') AS month,
                   COUNT(*)                                               AS new_count
            FROM students s
            WHERE s.created_at >= :from
            GROUP BY date_trunc('month', s.created_at)
            ORDER BY date_trunc('month', s.created_at)
            """, nativeQuery = true)
    List<Object[]> countMonthlyEnrollmentsSince(@Param("from") Instant from);

    long countByIsActiveAndUpdatedAtBetween(Boolean isActive, Instant from, Instant to);

    long countByIsActiveAndUpdatedAtBefore(Boolean isActive, Instant cutoff);

    @Query(value = """
            SELECT to_char(date_trunc('month', s.updated_at), 'YYYY-MM') AS month,
                   COUNT(*)                                               AS dropout_count
            FROM students s
            WHERE s.is_active = false
              AND s.updated_at >= :from
            GROUP BY date_trunc('month', s.updated_at)
            ORDER BY date_trunc('month', s.updated_at)
            """, nativeQuery = true)
    List<Object[]> countMonthlyDropoutsSince(@Param("from") Instant from);

    boolean existsByUserLoginId(String userLoginId);

    boolean existsByCanonicalPhone(String phone);

    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END FROM Student s WHERE s.canonicalPhone = :phone AND s.id != :excludeId")
    boolean existsByCanonicalPhoneExcluding(@Param("phone") String phone, @Param("excludeId") Long excludeId);
}
