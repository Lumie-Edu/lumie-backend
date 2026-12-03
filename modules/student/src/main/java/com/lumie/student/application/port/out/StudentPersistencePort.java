package com.lumie.student.application.port.out;

import com.lumie.student.api.StudentService.StudentAccountLink;
import com.lumie.student.api.StudentService.ActiveStudentIdentity;
import com.lumie.student.domain.entity.Student;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Application-owned persistence operations for students. */
public interface StudentPersistencePort {

    void detachForLinkedAccountDeletion(Student student);

    Student save(Student student);

    List<Student> saveAll(Iterable<Student> students);

    Optional<Student> findById(Long id);

    List<Student> findAllById(Iterable<Long> ids);

    PageResult<Student> findAll(PageQuery pageable);

    Optional<Student> findByUserId(Long userId);

    List<Student> findByUserIdIn(Collection<Long> userIds);

    Optional<Student> findByUserLoginId(String userLoginId);

    Optional<Student> findByCanonicalPhone(String phone);

    PageResult<Student> findByIsActive(Boolean isActive, PageQuery pageable);

    List<ActiveStudentIdentity> findActiveChatbotIdentities(PageQuery pageable);

    PageResult<ActiveStudentIdentity> pageActiveChatbotIdentities(PageQuery pageable);

    List<StudentAccountLink> findAccountLinksByStudentIds(List<Long> studentIds);

    List<Long> findRegisteredAccountIds(List<Long> accountIds);
    List<Long> findStudentIdsByAccountIds(List<Long> accountIds, PageQuery pageable);

    List<ActiveStudentIdentity> findActiveChatbotIdentitiesByStudentIds(List<Long> studentIds);

    List<Long> findActiveStudentIdsByAccountIds(List<Long> accountIds, PageQuery pageable);

    List<ActiveStudentIdentity> findActiveChatbotIdentitiesByAccountIds(
            List<Long> accountIds, List<Long> allowedStudentIds, PageQuery pageable);

    Optional<ActiveStudentIdentity> findActiveChatbotIdentity(Long studentId);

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

    PageResult<Student> search(Boolean isActive, String search, Collection<Long> includedStudentIds,
                         Collection<Long> excludedStudentIds, PageQuery pageable);
}
