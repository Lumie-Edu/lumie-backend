package com.lumie.assignment.application.port.out;

import com.lumie.assignment.domain.entity.AssignmentSubmission;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

public interface AssignmentSubmissionPersistencePort {
    PageResult<AssignmentSubmission> findByAssignmentId(Long assignmentId, PageQuery pageable);
    List<AssignmentSubmission> findAllByAssignmentId(Long assignmentId);
    List<AssignmentSubmission> findAllByAssignmentIdIn(Collection<Long> assignmentIds);
    PageResult<AssignmentSubmission> findByStudentId(Long studentId, PageQuery pageable);
    PageResult<AssignmentSubmission> findByAssignmentIdAndStudentId(Long assignmentId, Long studentId, PageQuery pageable);
    Optional<AssignmentSubmission> findFirstByAssignmentIdAndStudentId(Long assignmentId, Long studentId);
    Optional<SubmissionScore> findChatbotSubmissionScore(Long assignmentId, Long studentId);
    Optional<SubmissionScore> submissionScoreForExam(long examId, long studentId);
    record SubmissionScore(Integer score, Long examResultId) {}

    boolean existsByAssignmentIdAndStudentId(Long assignmentId, Long studentId);
    List<Long> findAssignmentIdsByStudentId(Long studentId);
    List<Object[]> countGroupedByStatus();
    List<Object[]> countGroupedByStatusSince(Instant from);
    Optional<AssignmentSubmission> findById(Long id);
    AssignmentSubmission save(AssignmentSubmission submission);
}
