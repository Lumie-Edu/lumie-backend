package com.lumie.student.application.port.out;

import com.lumie.student.api.StudentService.StudentAccountLink;
import com.lumie.student.api.StudentService.ActiveStudentIdentity;
import com.lumie.student.domain.entity.Student;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Application-owned persistence operations for students. */
public interface StudentPersistencePort {

    Student save(Student student);

    List<Student> saveAll(Iterable<Student> students);

    Optional<Student> findById(Long id);

    List<Student> findAllById(Iterable<Long> ids);

    Page<Student> findAll(Pageable pageable);

    Optional<Student> findByUserId(Long userId);

    List<Student> findByUserIdIn(Collection<Long> userIds);

    Optional<Student> findByUserLoginId(String userLoginId);

    Optional<Student> findByCanonicalPhone(String phone);

    Page<Student> findByIsActive(Boolean isActive, Pageable pageable);

    List<ActiveStudentIdentity> findActiveAssistantIdentities(Pageable pageable);

    Page<ActiveStudentIdentity> pageActiveAssistantIdentities(Pageable pageable);

    List<StudentAccountLink> findAccountLinksByStudentIds(List<Long> studentIds);

    List<Long> findRegisteredAccountIds(List<Long> accountIds);
    List<Long> findStudentIdsByAccountIds(List<Long> accountIds, Pageable pageable);

    List<ActiveStudentIdentity> findActiveAssistantIdentitiesByStudentIds(List<Long> studentIds);

    List<Long> findActiveStudentIdsByAccountIds(List<Long> accountIds, Pageable pageable);

    List<ActiveStudentIdentity> findActiveAssistantIdentitiesByAccountIds(
            List<Long> accountIds, List<Long> allowedStudentIds, Pageable pageable);

    Optional<ActiveStudentIdentity> findActiveAssistantIdentity(Long studentId);

    boolean lockActiveStudentAccountLink(long studentId, long accountId);

    Instant withdrawalCaptureStartedAt();

    List<com.lumie.student.api.StudentService.Withdrawal> findWithdrawals(
            Instant from, Instant through, int limit);

    long countByIsActive(Boolean isActive);

    long countByCreatedAtBetween(Instant from, Instant to);

    long countByCreatedAtBefore(Instant cutoff);

    List<Object[]> countMonthlyEnrollmentsSince(Instant from);

    long countByIsActiveAndUpdatedAtBetween(Boolean isActive, Instant from, Instant to);

    long countByIsActiveAndUpdatedAtBefore(Boolean isActive, Instant cutoff);

    List<Object[]> countMonthlyDropoutsSince(Instant from);

    boolean existsByUserLoginId(String userLoginId);

    boolean existsByCanonicalPhone(String phone);

    boolean existsByCanonicalPhoneExcluding(String phone, Long excludeId);

    Page<Student> search(Boolean isActive, String search, Collection<Long> includedStudentIds,
                         Collection<Long> excludedStudentIds, Pageable pageable);
}
