package com.lumie.assignment.adapter.out.persistence;

import com.lumie.assignment.application.port.out.AssignmentRecipientPersistencePort;
import com.lumie.assignment.domain.entity.AssignmentRecipient;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class AssignmentRecipientPersistenceAdapter implements AssignmentRecipientPersistencePort {
    private final AssignmentRecipientJpaRepository repository;

    @Override public List<AssignmentRecipient> findByAssignmentId(Long id) { return repository.findByAssignmentId(id); }
    @Override public List<AssignmentRecipient> findByAssignmentIdIn(Collection<Long> ids) { return repository.findByAssignmentIdIn(ids); }
    @Override public boolean existsByAssignmentIdAndSourceProvenance(Long id, String provenance) { return repository.existsByAssignmentIdAndSourceProvenance(id, provenance); }
    @Override public boolean existsByAssignmentIdAndStudentId(Long id, Long studentId) { return repository.existsByAssignmentIdAndStudentId(id, studentId); }
    @Override public Optional<AssignmentRecipient> findByAssignmentIdAndStudentId(Long id, Long studentId) { return repository.findByAssignmentIdAndStudentId(id, studentId); }
    @Override public List<Long> findAssignmentIdsByStudentId(Long studentId) { return repository.findAssignmentIdsByStudentId(studentId); }
    @Override public List<Long> findStudentIdsByAssignmentId(Long id) { return repository.findStudentIdsByAssignmentId(id); }
    @Override
    public Optional<com.lumie.assignment.api.AssignmentService.RecipientContext> recipientContextForExam(
            long examId, long studentId) {
        return repository.storedRecipientForExam(examId, studentId)
                .map(stored -> new com.lumie.assignment.api.AssignmentService.RecipientContext(
                        stored, repository.targetClassIdsForExam(examId)));
    }

    @Override
    public Optional<List<Long>> historicalUnsubmittedIdsForExam(long examId, Instant asOf, int limit) {
        return repository.assignmentIdForExam(examId).flatMap(id -> {
            var rows = repository.unsubmittedHistory(id, asOf, limit);
            if (rows.isEmpty()) return Optional.empty();
            return Optional.of(rows.stream().map(AssignmentRecipientJpaRepository.HistoricalUnsubmittedColumns::getStudentId)
                    .filter(java.util.Objects::nonNull).toList());
        });
    }

    @Override
    public List<Long> unsubmittedStudentIdsForExam(long examId, List<Long> visibleStudentIds, int limit) {
        if (visibleStudentIds != null && visibleStudentIds.isEmpty()) return List.of();
        return repository.unsubmittedStudentIdsForExam(examId, visibleStudentIds != null,
                visibleStudentIds == null ? List.of(0L) : visibleStudentIds, limit);
    }

    @Override
    public Optional<com.lumie.assignment.api.AssignmentService.SubmissionCounts> submissionCountsForExam(
            long examId, List<Long> allowedClassIds, List<Long> visibleStudentIds) {
        var classes = allowedClassIds == null || allowedClassIds.isEmpty() ? List.of(0L) : allowedClassIds;
        var students = visibleStudentIds == null || visibleStudentIds.isEmpty() ? List.of(0L) : visibleStudentIds;
        return repository.submissionCountsForExam(examId, visibleStudentIds != null || allowedClassIds != null,
                classes, students).map(row -> new com.lumie.assignment.api.AssignmentService.SubmissionCounts(
                        row.getRecipientCount(), row.getSubmittedCount()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<RecipientSubmissionStatus> findAssistantSubmissionStatuses(Long assignmentId, Collection<Long> visibleStudentIds) {
        var statuses = visibleStudentIds == null
                ? repository.findAssistantSubmissionStatuses(assignmentId)
                : repository.findScopedAssistantSubmissionStatuses(assignmentId, visibleStudentIds);
        return statuses.stream()
                .map(status -> new RecipientSubmissionStatus(status.getStudentId(), status.getSubmitted()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<List<RecipientSubmissionStatus>> findAssistantSubmissionHistory(
            Long assignmentId, Instant asOf, Collection<Long> visibleStudentIds) {
        List<AssignmentRecipientJpaRepository.AssistantRecipientStatus> rows;
        if (visibleStudentIds == null) {
            rows = repository.findAssistantSubmissionHistory(assignmentId, asOf);
        } else if (visibleStudentIds.isEmpty()) {
            rows = repository.findAssistantHistoryCoverage(assignmentId, asOf);
        } else {
            rows = repository.findScopedAssistantSubmissionHistory(assignmentId, asOf, visibleStudentIds);
        }
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(rows.stream()
                .filter(row -> row.getStudentId() != null)
                .map(row -> new RecipientSubmissionStatus(row.getStudentId(), row.getSubmitted()))
                .toList());
    }

    @Override public List<Long> findAssignmentIdsByStudentIdIn(Collection<Long> ids) { return repository.findAssignmentIdsByStudentIdIn(ids); }
    @Override public List<AssignmentRecipient> saveAll(Collection<AssignmentRecipient> recipients) { return repository.saveAll(recipients); }
}
