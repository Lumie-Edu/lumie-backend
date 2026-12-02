package com.lumie.assignment.application.port.out;

import com.lumie.assignment.domain.entity.AssignmentRecipient;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AssignmentRecipientPersistencePort {
    List<AssignmentRecipient> findByAssignmentId(Long assignmentId);
    List<AssignmentRecipient> findByAssignmentIdIn(Collection<Long> assignmentIds);
    boolean existsByAssignmentIdAndSourceProvenance(Long assignmentId, String sourceProvenance);
    boolean existsByAssignmentIdAndStudentId(Long assignmentId, Long studentId);
    Optional<AssignmentRecipient> findByAssignmentIdAndStudentId(Long assignmentId, Long studentId);
    List<Long> findAssignmentIdsByStudentId(Long studentId);
    List<Long> findStudentIdsByAssignmentId(Long assignmentId);
    Optional<com.lumie.assignment.api.AssignmentService.SubmissionCounts> submissionCountsForExam(
            long examId, List<Long> allowedClassIds, List<Long> visibleStudentIds);

    Optional<com.lumie.assignment.api.AssignmentService.RecipientContext> recipientContextForExam(long examId, long studentId);

    Optional<List<Long>> historicalUnsubmittedIdsForExam(long examId, Instant asOf, int limit);

    List<Long> unsubmittedStudentIdsForExam(long examId, List<Long> visibleStudentIds, int limit);

    List<RecipientSubmissionStatus> findAssistantSubmissionStatuses(Long assignmentId, Collection<Long> visibleStudentIds);

    Optional<List<RecipientSubmissionStatus>> findAssistantSubmissionHistory(
            Long assignmentId, Instant asOf, Collection<Long> visibleStudentIds);

    record RecipientSubmissionStatus(Long studentId, boolean submitted) {}
    List<Long> findAssignmentIdsByStudentIdIn(Collection<Long> studentIds);
    List<AssignmentRecipient> saveAll(Collection<AssignmentRecipient> recipients);
}
