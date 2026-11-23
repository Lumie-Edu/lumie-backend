package com.lumie.assignment.api;

import java.util.List;
import java.util.Optional;

public interface AssignmentService {

    Optional<AssignmentData> getAssignment(String tenantSlug, Long assignmentId);

    AssignmentListData getAssignmentsByClass(String tenantSlug, Long classId, int page, int size);

    List<AssistantAssignmentData> searchAssistantAssignments(String tenantSlug, List<Long> classIds,
                                                             String keyword, int page, int size);

    AssistantAssignmentStatsData getAssistantSubmissionStats(String tenantSlug, Long assignmentId);

    record AssistantAssignmentData(Long id, String name, Long classId, String className) {}

    record AssistantAssignmentStatsData(long recipientCount, long submittedCount,
                                        List<Long> unsubmittedStudentIds) {}

    record AssignmentData(
            Long id,
            String examName,
            String status,
            String createdAt,
            String updatedAt
    ) {}

    record AssignmentListData(
            List<AssignmentData> assignments,
            long totalCount,
            int page,
            int size
    ) {}
}
