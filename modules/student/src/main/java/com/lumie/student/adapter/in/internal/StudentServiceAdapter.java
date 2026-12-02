package com.lumie.student.adapter.in.internal;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.student.api.StudentService;
import com.lumie.common.util.PhoneNumberUtils;
import com.lumie.student.domain.entity.Student;
import com.lumie.student.application.port.out.StudentPersistencePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * In-process implementation of {@link StudentService} exposed by
 * student-svc. Other modules in the monolith inject this Spring bean to look
 * up Student data without going through the public REST API.
 *
 * Tenant scoping is enforced upstream via {@code TenantContextHolder}; the
 * {@code tenantSlug} arg is currently informational and kept on the contract
 * for symmetry with other internal-service contracts.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StudentServiceAdapter implements StudentService {

    private final StudentPersistencePort studentRepository;

    @Override
    public Optional<StudentData> getStudent(String tenantSlug, Long studentId) {
        log.debug("internal.getStudent slug={} id={}", tenantSlug, studentId);
        return studentRepository.findById(studentId).map(this::toData);
    }

    @Override
    public StudentListData getStudentsByIds(String tenantSlug, List<Long> studentIds) {
        log.debug("internal.getStudentsByIds slug={} count={}", tenantSlug,
                studentIds == null ? 0 : studentIds.size());
        if (studentIds == null || studentIds.isEmpty()) {
            return new StudentListData(List.of(), 0L, 0, 0);
        }
        List<StudentData> students = studentRepository.findAllById(studentIds).stream()
                .map(this::toData)
                .toList();
        return new StudentListData(students, students.size(), 0, students.size());
    }

    @Override
    public Optional<StudentData> getStudentByPhone(String tenantSlug, String phone) {
        log.debug("internal.getStudentByPhone slug={}", tenantSlug);
        return studentRepository.findByCanonicalPhone(PhoneNumberUtils.toDigits(phone)).map(this::toData);
    }

    @Override
    public StudentListData getStudentsByUserIds(String tenantSlug, List<Long> userIds) {
        log.debug("internal.getStudentsByUserIds slug={} count={}", tenantSlug,
                userIds == null ? 0 : userIds.size());
        if (userIds == null || userIds.isEmpty()) {
            return new StudentListData(List.of(), 0L, 0, 0);
        }
        List<StudentData> students = studentRepository.findByUserIdIn(userIds).stream()
                .map(this::toData)
                .toList();
        return new StudentListData(students, students.size(), 0, students.size());
    }

    @Override
    public ValidateStudentResult validateStudent(String tenantSlug, Long studentId) {
        log.debug("internal.validateStudent slug={} id={}", tenantSlug, studentId);
        return studentRepository.findById(studentId)
                .map(s -> new ValidateStudentResult(s.isActive(),
                        s.isActive() ? "OK" : "INACTIVE", studentId))
                .orElseGet(() -> new ValidateStudentResult(false, "NOT_FOUND", studentId));
    }

    @Override
    public List<Long> searchUserIds(String tenantSlug, String keyword) {
        log.debug("internal.searchUserIds slug={} keyword={}", tenantSlug, keyword);
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        return studentRepository.search(
                null,
                keyword,
                null,
                null,
                org.springframework.data.domain.PageRequest.of(0, 1000)
                )
                .stream()
                .map(Student::getUserId)
                .filter(id -> id != null)
                .toList();
    }

    @Override
    public long countActiveStudents(String tenantSlug) {
        return studentRepository.countByIsActive(true);
    }

    @Override
    public List<ActiveStudentIdentity> findActiveAssistantIdentities(int limit) {
        if (limit < 1 || limit > 1001) {
            throw new IllegalArgumentException("Invalid active student identity limit");
        }
        return studentRepository.findActiveAssistantIdentities(org.springframework.data.domain.PageRequest.of(0, limit));
    }

    @Override
    public ActiveStudentIdentityPage pageActiveAssistantIdentities(int page, int size) {
        if (page < 0 || size < 1 || size > 50) {
            throw new IllegalArgumentException("Invalid assistant student page");
        }
        var result = studentRepository.pageActiveAssistantIdentities(
                org.springframework.data.domain.PageRequest.of(page, size));
        return new ActiveStudentIdentityPage(result.getContent(), result.getTotalElements(),
                result.getNumber(), result.getSize(), result.hasNext());
    }

    @Override
    public List<StudentAccountLink> findAccountLinksByStudentIds(List<Long> studentIds) {
        TenantContextHolder.getRequiredTenantId();
        return studentIds.isEmpty() ? List.of() : studentRepository.findAccountLinksByStudentIds(studentIds);
    }

    @Override
    public List<Long> findStudentIdsByAccountIds(List<Long> accountIds, int limit) {
        TenantContextHolder.getRequiredTenantId();
        if (limit < 1 || limit > 21 || accountIds.size() > 1000) throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        return accountIds.isEmpty() ? List.of() : studentRepository.findStudentIdsByAccountIds(accountIds, PageRequest.ofSize(limit));
    }

    @Override
    public List<Long> findRegisteredAccountIds(List<Long> accountIds) {
        TenantContextHolder.getRequiredTenantId();
        return accountIds.isEmpty() ? List.of() : studentRepository.findRegisteredAccountIds(accountIds);
    }

    @Override
    public List<ActiveStudentIdentity> findActiveAssistantIdentitiesByStudentIds(List<Long> studentIds) {
        return studentIds.isEmpty() ? List.of() : studentRepository.findActiveAssistantIdentitiesByStudentIds(studentIds);
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public boolean lockActiveStudentAccountLink(long studentId, long accountId) {
        TenantContextHolder.getRequiredTenantId();
        return studentRepository.lockActiveStudentAccountLink(studentId, accountId);
    }

    @Override
    public List<Long> findActiveStudentIdsByAccountIds(List<Long> accountIds, int limit) {
        TenantContextHolder.getRequiredTenantId();
        if (limit < 1 || limit > 21 || accountIds.size() > 1000) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        }
        return accountIds.isEmpty() ? List.of()
                : studentRepository.findActiveStudentIdsByAccountIds(accountIds, PageRequest.ofSize(limit));
    }

    @Override
    public List<ActiveStudentIdentity> findActiveAssistantIdentitiesByAccountIds(
            List<Long> accountIds, List<Long> allowedStudentIds, int limit) {
        if (limit < 1 || limit > 21 || accountIds.size() > 1000) {
            throw new com.lumie.common.exception.BusinessException(com.lumie.common.exception.CommonErrorCode.INVALID_INPUT);
        }
        if (accountIds.isEmpty() || (allowedStudentIds != null && allowedStudentIds.isEmpty())) return List.of();
        return studentRepository.findActiveAssistantIdentitiesByAccountIds(
                accountIds, allowedStudentIds, org.springframework.data.domain.PageRequest.of(0, limit));
    }

    @Override
    public Optional<ActiveStudentIdentity> findActiveAssistantIdentity(Long studentId) {
        return studentRepository.findActiveAssistantIdentity(studentId);
    }

    @Override
    public WithdrawalHistory findAssistantWithdrawals(Instant from, Instant through, int limit) {
        if (from == null || through == null || through.isBefore(from) || limit < 1 || limit > 51) {
            throw new com.lumie.common.exception.BusinessException(com.lumie.common.exception.CommonErrorCode.INVALID_INPUT);
        }
        Instant coveredFrom = studentRepository.withdrawalCaptureStartedAt();
        if (coveredFrom == null) {
            throw new IllegalStateException("Student withdrawal capture start is missing");
        }
        var effectiveFrom = from.isAfter(coveredFrom) ? from : coveredFrom;
        var events = effectiveFrom.isAfter(through) ? List.<Withdrawal>of()
                : studentRepository.findWithdrawals(effectiveFrom, through, limit);
        return new WithdrawalHistory(coveredFrom, events);
    }

    @Override
    public AssistantStudentListData listActiveStudents(String tenantSlug, int page, int size) {
        if (page < 0 || size < 1 || size > 50) {
            throw new IllegalArgumentException("Invalid assistant student page");
        }
        var result = studentRepository.findByIsActive(true,
                org.springframework.data.domain.PageRequest.of(page, size,
                        org.springframework.data.domain.Sort.by("id").ascending()));
        return new AssistantStudentListData(
                result.getContent().stream()
                        .map(student -> new AssistantStudentData(student.getId(), student.getStudentName(), student.isActive()))
                        .toList(),
                result.getTotalElements(),
                result.getNumber(),
                result.getSize(),
                result.hasNext());
    }

    private StudentData toData(Student s) {
        return new StudentData(
                s.getId(),
                s.getUserId(),
                s.getStudentName(),
                s.getStudentPhone(),
                s.getParentPhone(),
                s.isActive(),
                formatTs(s.getCreatedAt()),
                formatTs(s.getUpdatedAt())
        );
    }

    private static String formatTs(Instant ts) {
        return ts == null ? null : ts.toString();
    }
}
