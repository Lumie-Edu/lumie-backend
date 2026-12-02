package com.lumie.assignment.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AssignmentService {

    Optional<AssignmentData> getAssignment(String tenantSlug, Long assignmentId);

    AssignmentListData getAssignmentsByClass(String tenantSlug, Long classId, int page, int size);

    List<ChatbotAssignmentData> searchChatbotAssignments(String tenantSlug, List<Long> classIds,
                                                             String keyword, int page, int size);

    ChatbotAssignmentStatsData getChatbotSubmissionStats(String tenantSlug, Long assignmentId);

    ChatbotAssignmentStatsData getChatbotSubmissionStats(String tenantSlug, Long assignmentId, List<Long> visibleStudentIds);
    ChatbotAssignmentMatches findExactChatbotAssignments(String tenantSlug,String name,List<Long> allowedClassIds,List<Long> visibleStudentIds);
    Optional<ChatbotAssignmentDescriptor> getChatbotAssignment(String tenantSlug,Long assignmentId,List<Long> allowedClassIds,List<Long> visibleStudentIds);
    /** Counts over the assignment's fixed recipient roster for an already resolved Exam ID. */
    Optional<SubmissionCounts> submissionCountsForExam(long examId,
            List<Long> allowedClassIds, List<Long> visibleStudentIds);

    /** Unsubmitted recipient Student IDs for an already authorized assignment. */
    List<Long> unsubmittedStudentIdsForExam(long examId, List<Long> visibleStudentIds, int limit);

    Optional<ChatbotSubmissionScore> submissionScoreForExam(long examId, long studentId);

    Optional<RecipientContext> recipientContextForExam(long examId, long studentId);

    /** Empty Optional means no recorded coverage for the requested snapshot. */
    Optional<List<Long>> historicalUnsubmittedIdsForExam(long examId, Instant asOf, int limit);

    record RecipientContext(boolean storedRecipient, List<Long> targetClassIds) {
        public RecipientContext { targetClassIds = List.copyOf(targetClassIds); }
    }

    record SubmissionCounts(long recipientCount, long submittedCount) {}

    /** Minimal checks for an explicit reference in the already authorized current tenant. */
    boolean hasChatbotAssignment(String tenantSlug, long assignmentId);
    List<Long> getChatbotRecipientIds(String tenantSlug, long assignmentId);
    boolean isChatbotRecipient(String tenantSlug, long assignmentId, long studentId);

    ChatbotSubmissionSummary getChatbotSubmissionSummary(String tenantSlug,Long assignmentId,List<Long> visibleStudentIds);
    /**
     * Returns empty for unavailable or invisible history. A known empty roster has a summary.
     * Null visibleStudentIds represents full-roster access authorized by the caller.
     */
    Optional<ChatbotSubmissionSummary> getChatbotSubmissionHistory(String tenantSlug, Long assignmentId,
                                                                        Instant asOf, List<Long> visibleStudentIds);

    /** The caller must supply a student ID authorized for this actor and assignment. */
    Optional<ChatbotSubmissionScore> getChatbotSubmissionScore(String tenantSlug, Long assignmentId, Long studentId);

    record ChatbotSubmissionScore(Integer score, Long examResultId) {}

    record ChatbotAssignmentDescriptor(Long id,String name,List<Long> classIds,String dueDate,String createdAt) {
        public ChatbotAssignmentDescriptor { classIds=List.copyOf(classIds); }
    }
    record ChatbotAssignmentMatches(List<ChatbotAssignmentDescriptor> assignments,long totalCount,boolean complete) {
        public ChatbotAssignmentMatches { assignments=List.copyOf(assignments); }
    }
    record ChatbotSubmissionSummary(long recipientCount,long submittedCount,Double percentage,List<Long> unsubmittedStudentIds,List<Long> recipientStudentIds) {
        public ChatbotSubmissionSummary { unsubmittedStudentIds=List.copyOf(unsubmittedStudentIds); recipientStudentIds=List.copyOf(recipientStudentIds); }
    }

    record ChatbotAssignmentData(Long id, String name, Long classId, String className) {}

    record ChatbotAssignmentStatsData(long recipientCount, long submittedCount,
                                        List<Long> unsubmittedStudentIds, List<Long> recipientStudentIds) {
        public ChatbotAssignmentStatsData(long recipientCount, long submittedCount, List<Long> unsubmittedStudentIds) {
            this(recipientCount, submittedCount, unsubmittedStudentIds, List.of());
        }
    }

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
