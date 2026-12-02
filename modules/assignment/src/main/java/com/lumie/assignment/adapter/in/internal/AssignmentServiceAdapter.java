package com.lumie.assignment.adapter.in.internal;

import com.lumie.assignment.application.dto.response.AssignmentResponse;
import com.lumie.assignment.application.service.AssignmentQueryService;
import com.lumie.assignment.application.service.AssistantAssignmentQueryService;
import com.lumie.assignment.domain.exception.AssignmentErrorCode;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.assignment.application.port.out.AssignmentRecipientPersistencePort;
import com.lumie.assignment.application.port.out.AssignmentRecipientPersistencePort.RecipientSubmissionStatus;
import com.lumie.assignment.application.port.out.AssignmentSubmissionPersistencePort;
import com.lumie.classroom.api.ClassService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.Objects;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
public class AssignmentServiceAdapter implements AssignmentService {

    private final AssignmentQueryService assignmentQueryService;
    private final AssignmentRecipientPersistencePort recipients;
    private final AssignmentSubmissionPersistencePort submissions;
    private final ClassService classes;
    private final AssistantAssignmentQueryService assistantQueries;

    @Override public AssistantAssignmentMatches findExactAssistantAssignments(String tenantSlug,String name,List<Long> allowedClassIds,List<Long> visibleStudentIds) {
        return TenantContextHolder.withinContext(tenantSlug,() -> assistantQueries.findExact(name,allowedClassIds,visibleStudentIds));
    }
    @Override public Optional<AssistantAssignmentDescriptor> getAssistantAssignment(String tenantSlug,Long assignmentId,List<Long> allowedClassIds,List<Long> visibleStudentIds) {
        return TenantContextHolder.withinContext(tenantSlug,() -> assistantQueries.get(assignmentId,allowedClassIds,visibleStudentIds));
    }
    @Override
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Optional<RecipientContext> recipientContextForExam(long examId, long studentId) {
        TenantContextHolder.getRequiredTenantId();
        return recipients.recipientContextForExam(examId, studentId);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Optional<List<Long>> historicalUnsubmittedIdsForExam(long examId, Instant asOf, int limit) {
        TenantContextHolder.getRequiredTenantId();
        if (asOf == null || limit < 1 || limit > 51) {
            throw new BusinessException(com.lumie.common.exception.CommonErrorCode.INVALID_INPUT);
        }
        return recipients.historicalUnsubmittedIdsForExam(examId, asOf, limit);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public List<Long> unsubmittedStudentIdsForExam(long examId, List<Long> visibleStudentIds, int limit) {
        TenantContextHolder.getRequiredTenantId();
        if (limit < 1 || limit > 50) throw new BusinessException(com.lumie.common.exception.CommonErrorCode.INVALID_INPUT);
        return recipients.unsubmittedStudentIdsForExam(examId, visibleStudentIds, limit);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Optional<SubmissionCounts> submissionCountsForExam(
            long examId, List<Long> allowedClassIds, List<Long> visibleStudentIds) {
        TenantContextHolder.getRequiredTenantId();
        return recipients.submissionCountsForExam(examId, allowedClassIds, visibleStudentIds);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public boolean hasAssistantAssignment(String tenantSlug, long assignmentId) {
        return isCurrentTenant(tenantSlug) && assignmentQueryService.existsAssistantAssignment(assignmentId);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public List<Long> getAssistantRecipientIds(String tenantSlug, long assignmentId) {
        return isCurrentTenant(tenantSlug)
                ? List.copyOf(recipients.findStudentIdsByAssignmentId(assignmentId)) : List.of();
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public boolean isAssistantRecipient(String tenantSlug, long assignmentId, long studentId) {
        return isCurrentTenant(tenantSlug) && recipients.existsByAssignmentIdAndStudentId(assignmentId, studentId);
    }

    @Override
    public AssistantSubmissionSummary getAssistantSubmissionSummary(String tenantSlug, Long assignmentId,
                                                                    List<Long> visibleStudentIds) {
        var stats = submissionStats(tenantSlug, assignmentId, visibleStudentIds == null ? null : Set.copyOf(visibleStudentIds));
        return toSubmissionSummary(stats);
    }

    @Override
    public Optional<AssistantSubmissionSummary> getAssistantSubmissionHistory(String tenantSlug, Long assignmentId,
                                                                               Instant asOf, List<Long> visibleStudentIds) {
        if (!isCurrentTenant(tenantSlug) || asOf == null) {
            return Optional.empty();
        }
        return recipients.findAssistantSubmissionHistory(assignmentId, asOf,
                        visibleStudentIds == null ? null : Set.copyOf(visibleStudentIds))
                .map(statuses -> toSubmissionSummary(toSubmissionStats(statuses)));
    }

    private AssistantSubmissionSummary toSubmissionSummary(AssistantAssignmentStatsData stats) {
        Double percentage = stats.recipientCount() == 0 ? null : stats.submittedCount() * 100.0 / stats.recipientCount();
        return new AssistantSubmissionSummary(stats.recipientCount(), stats.submittedCount(), percentage,
                stats.unsubmittedStudentIds(), stats.recipientStudentIds());
    }

    @Override
    public Optional<AssignmentData> getAssignment(String tenantSlug, Long assignmentId) {
        return TenantContextHolder.withinContext(tenantSlug, () -> {
            try {
                AssignmentResponse response = assignmentQueryService.getAssignment(assignmentId);
                return Optional.of(toAssignmentData(response));
            } catch (BusinessException e) {
                if (e.getErrorCode() != AssignmentErrorCode.ASSIGNMENT_NOT_FOUND) throw e;
                return Optional.<AssignmentData>empty();
            }
        });
    }

    @Override
    public AssignmentListData getAssignmentsByClass(String tenantSlug, Long classId, int page, int size) {
        return TenantContextHolder.withinContext(tenantSlug, () -> {
            Page<AssignmentResponse> assignments = assignmentQueryService.getAssignmentsByClass(classId,
                    PageRequest.of(page, size));
            return new AssignmentListData(
                    assignments.getContent().stream().map(this::toAssignmentData).toList(),
                    assignments.getTotalElements(), page, size
            );
        });
    }

    @Override
    public List<AssistantAssignmentData> searchAssistantAssignments(
            String tenantSlug, List<Long> classIds, String keyword, int page, int size) {
        return TenantContextHolder.withinContext(tenantSlug, () -> {
            if (classIds == null || classIds.size() > 50 || page < 0 || size < 1 || size > 50) {
                throw new IllegalArgumentException("Invalid assistant assignment search scope");
            }
            String normalized = keyword == null ? "" : keyword.strip().toLowerCase(java.util.Locale.ROOT);
            List<AssistantAssignmentData> matches = new ArrayList<>();
            for (Long classId : classIds) {
                ClassService.ClassData classData = classes.getClass(tenantSlug, classId).orElse(null);
                if (classData == null) {
                    continue;
                }
                AssignmentListData results = getAssignmentsByClass(tenantSlug, classId, 0, 50);
                results.assignments().stream()
                        .filter(assignment -> assignment.examName() != null
                                && assignment.examName().toLowerCase(java.util.Locale.ROOT).contains(normalized))
                        .map(assignment -> new AssistantAssignmentData(
                                assignment.id(), assignment.examName(), classId, classData.name()))
                        .forEach(matches::add);
            }
            return matches.stream().distinct().limit(size).toList();
        });
    }

    @Override
    public AssistantAssignmentStatsData getAssistantSubmissionStats(String tenantSlug, Long assignmentId) {
        return submissionStats(tenantSlug, assignmentId, null);
    }

    @Override
    public AssistantAssignmentStatsData getAssistantSubmissionStats(String tenantSlug, Long assignmentId, List<Long> visibleStudentIds) {
        return submissionStats(tenantSlug, assignmentId, Set.copyOf(Objects.requireNonNull(visibleStudentIds)));
    }

    private AssistantAssignmentStatsData submissionStats(String tenantSlug, Long assignmentId, Set<Long> visibleStudentIds) {
        if (!isCurrentTenant(tenantSlug) || (visibleStudentIds != null && visibleStudentIds.isEmpty())) {
            return new AssistantAssignmentStatsData(0, 0, List.of(), List.of());
        }
        return toSubmissionStats(recipients.findAssistantSubmissionStatuses(assignmentId, visibleStudentIds));
    }

    @Override
    public Optional<AssistantSubmissionScore> submissionScoreForExam(long examId, long studentId) {
        TenantContextHolder.getRequiredTenantId();
        return submissions.submissionScoreForExam(examId, studentId)
                .map(score -> new AssistantSubmissionScore(score.score(), score.examResultId()));
    }

    @Override
    public Optional<AssistantSubmissionScore> getAssistantSubmissionScore(String tenantSlug, Long assignmentId, Long studentId) {
        if (!isCurrentTenant(tenantSlug)) {
            return Optional.empty();
        }
        return submissions.findAssistantSubmissionScore(assignmentId, studentId)
                .map(score -> new AssistantSubmissionScore(score.score(), score.examResultId()));
    }

    private boolean isCurrentTenant(String tenantSlug) {
        return tenantSlug != null && tenantSlug.equals(TenantContextHolder.getTenantSlug())
                && TenantContextHolder.getTenantId() != null;
    }

    private AssistantAssignmentStatsData toSubmissionStats(List<RecipientSubmissionStatus> statuses) {
        List<Long> recipientIds = statuses.stream().map(RecipientSubmissionStatus::studentId).sorted().toList();
        List<Long> unsubmittedIds = statuses.stream().filter(status -> !status.submitted())
                .map(RecipientSubmissionStatus::studentId).sorted().toList();
        return new AssistantAssignmentStatsData(
                recipientIds.size(), recipientIds.size() - unsubmittedIds.size(), unsubmittedIds, recipientIds);
    }

    private AssignmentData toAssignmentData(AssignmentResponse response) {
        return new AssignmentData(
                response.id(),
                response.examName(),
                response.status() != null ? response.status().name() : "ACTIVE",
                response.createdAt() != null ? response.createdAt().toString() : "",
                response.updatedAt() != null ? response.updatedAt().toString() : ""
        );
    }
}
