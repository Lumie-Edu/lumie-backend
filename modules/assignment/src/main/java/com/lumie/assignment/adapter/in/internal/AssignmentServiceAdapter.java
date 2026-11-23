package com.lumie.assignment.adapter.in.internal;

import com.lumie.assignment.application.dto.response.AssignmentResponse;
import com.lumie.assignment.application.service.AssignmentQueryService;
import com.lumie.assignment.domain.exception.AssignmentErrorCode;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.assignment.application.port.out.AssignmentRecipientPersistencePort;
import com.lumie.assignment.application.port.out.AssignmentSubmissionPersistencePort;
import com.lumie.classroom.api.ClassService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.ArrayList;
import java.util.HashSet;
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
        return TenantContextHolder.withinContext(tenantSlug, () -> {
            Set<Long> recipientIds = new HashSet<>(recipients.findStudentIdsByAssignmentId(assignmentId));
            Set<Long> submittedIds = submissions.findAllByAssignmentId(assignmentId).stream()
                    .filter(submission -> submission.getStatus() != com.lumie.assignment.domain.vo.SubmissionStatus.PENDING)
                    .map(com.lumie.assignment.domain.entity.AssignmentSubmission::getStudentId)
                    .filter(java.util.Objects::nonNull)
                    .filter(recipientIds::contains)
                    .collect(java.util.stream.Collectors.toSet());
            List<Long> unsubmitted = recipientIds.stream().filter(id -> !submittedIds.contains(id)).sorted().toList();
            return new AssistantAssignmentStatsData(recipientIds.size(), submittedIds.size(), unsubmitted);
        });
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
