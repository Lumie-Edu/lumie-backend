package com.lumie.student.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * In-process internal API exposed by student-svc and consumed by other services
 * (e.g. exam-svc) for cross-module student lookups within the monolith.
 */
public interface StudentService {

    Optional<StudentData> getStudent(String tenantSlug, Long studentId);

    StudentListData getStudentsByIds(String tenantSlug, List<Long> studentIds);

    Optional<StudentData> getStudentByPhone(String tenantSlug, String phone);

    StudentListData getStudentsByUserIds(String tenantSlug, List<Long> userIds);

    ValidateStudentResult validateStudent(String tenantSlug, Long studentId);

    List<Long> searchUserIds(String tenantSlug, String keyword);

    long countActiveStudents(String tenantSlug);

    /** Ordered bounded projection of active Student identities in the current tenant. */
    List<ActiveStudentIdentity> findActiveAssistantIdentities(int limit);

    /** Ordered active student IDs linked to the supplied account IDs in the current tenant. */
    List<Long> findActiveStudentIdsByAccountIds(List<Long> accountIds, int limit);

    /** Active students linked to the supplied account IDs. A null student scope permits all tenant students. */
    List<ActiveStudentIdentity> findActiveAssistantIdentitiesByAccountIds(
            List<Long> accountIds, List<Long> allowedStudentIds, int limit);

    Optional<ActiveStudentIdentity> findActiveAssistantIdentity(Long studentId);

    /** Keep the approved student/account link active until the caller's write transaction ends. */
    boolean lockActiveStudentAccountLink(long studentId, long accountId);

    /** Paginated roster of active Student identities in the current tenant, ordered by student ID. */
    ActiveStudentIdentityPage pageActiveAssistantIdentities(int page, int size);

    /** Active identities limited to the supplied Student IDs in the current tenant. */
    List<ActiveStudentIdentity> findActiveAssistantIdentitiesByStudentIds(List<Long> studentIds);

    /** Account links for the supplied Student IDs. The caller owns cohort selection. */
    List<StudentAccountLink> findAccountLinksByStudentIds(List<Long> studentIds);

    /** Account IDs that have a Student record in the current tenant, including inactive records. */
    List<Long> findRegisteredAccountIds(List<Long> accountIds);

    /** Student IDs linked to these accounts, including former students. */
    List<Long> findStudentIdsByAccountIds(List<Long> accountIds, int limit);

    record StudentAccountLink(Long studentId, Long userId) {}

    record ActiveStudentIdentity(Long studentId, Long userId) {}

    record ActiveStudentIdentityPage(List<ActiveStudentIdentity> students, long totalCount,
                                     int page, int size, boolean hasMore) {
        public ActiveStudentIdentityPage { students = List.copyOf(students); }
    }

    /** Confirmed withdrawal transitions from the capture start, ordered by event time and ID. */
    WithdrawalHistory findAssistantWithdrawals(Instant from, Instant through, int limit);

    record Withdrawal(Long studentId, Long userId, Instant withdrawnAt) {}

    record WithdrawalHistory(Instant coveredFrom, List<Withdrawal> events) {
        public WithdrawalHistory { events = List.copyOf(events); }
    }
    AssistantStudentListData listActiveStudents(String tenantSlug, int page, int size);

    record StudentData(
            Long id,
            Long userId,
            String studentName,
            String studentPhone,
            String parentPhone,
            boolean isActive,
            String createdAt,
            String updatedAt
    ) {
        public StudentData(Long id, Long userId, String studentName, String studentPhone,
                           boolean isActive, String createdAt, String updatedAt) {
            this(id, userId, studentName, studentPhone, null, isActive, createdAt, updatedAt);
        }
    }

    record StudentListData(
            List<StudentData> students,
            long totalCount,
            int page,
            int size
    ) {}

    record ValidateStudentResult(
            boolean valid,
            String message,
            Long studentId
    ) {}

    record AssistantStudentData(Long id, String studentName, boolean isActive) {}

    record AssistantStudentListData(List<AssistantStudentData> students, long totalCount,
                                    int page, int size, boolean hasMore) {}

}
