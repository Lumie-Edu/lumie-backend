package com.lumie.assignment.adapter.out.persistence;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.assignment.application.port.out.AssignmentSubmissionPersistencePort;
import com.lumie.assignment.domain.entity.AssignmentSubmission;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class AssignmentSubmissionPersistenceAdapter implements AssignmentSubmissionPersistencePort {
    private final AssignmentSubmissionJpaRepository repository;

    @Override public PageResult<AssignmentSubmission> findByAssignmentId(Long id, PageQuery pageable) { return SpringPaging.from(repository.findByAssignmentId(id, SpringPaging.toPageable(pageable))); }
    @Override public List<AssignmentSubmission> findAllByAssignmentId(Long id) { return repository.findAllByAssignmentId(id); }
    @Override public List<AssignmentSubmission> findAllByAssignmentIdIn(Collection<Long> ids) { return repository.findAllByAssignmentIdIn(ids); }
    @Override public PageResult<AssignmentSubmission> findByStudentId(Long id, PageQuery pageable) { return SpringPaging.from(repository.findByStudentId(id, SpringPaging.toPageable(pageable))); }
    @Override public PageResult<AssignmentSubmission> findByAssignmentIdAndStudentId(Long assignmentId, Long studentId, PageQuery pageable) { return SpringPaging.from(repository.findByAssignmentIdAndStudentId(assignmentId, studentId, SpringPaging.toPageable(pageable))); }
    @Override public Optional<AssignmentSubmission> findFirstByAssignmentIdAndStudentId(Long assignmentId, Long studentId) { return repository.findFirstByAssignmentIdAndStudentId(assignmentId, studentId); }
    @Override
    @Transactional(readOnly = true)
    public Optional<SubmissionScore> submissionScoreForExam(long examId, long studentId) {
        return repository.submissionScoreForExam(examId, studentId)
                .map(score -> new SubmissionScore(score.getScore(), score.getExamResultId()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SubmissionScore> findChatbotSubmissionScore(Long assignmentId, Long studentId) {
        return repository.findChatbotSubmissionScore(assignmentId, studentId)
                .map(score -> new SubmissionScore(score.getScore(), score.getExamResultId()));
    }

    @Override public boolean existsByAssignmentIdAndStudentId(Long assignmentId, Long studentId) { return repository.existsByAssignmentIdAndStudentId(assignmentId, studentId); }
    @Override public List<Long> findAssignmentIdsByStudentId(Long studentId) { return repository.findAssignmentIdsByStudentId(studentId); }
    @Override public List<Object[]> countGroupedByStatus() { return repository.countGroupedByStatus(); }
    @Override public List<Object[]> countGroupedByStatusSince(Instant from) { return repository.countGroupedByStatusSince(from); }
    @Override public Optional<AssignmentSubmission> findById(Long id) { return repository.findById(id); }
    @Override public AssignmentSubmission save(AssignmentSubmission submission) { return repository.save(submission); }
}
