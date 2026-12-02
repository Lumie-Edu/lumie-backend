package com.lumie.assignment.adapter.out.persistence;

import com.lumie.assignment.domain.entity.AssignmentRecipient;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AssignmentRecipientJpaRepository extends JpaRepository<AssignmentRecipient, Long> {
    List<AssignmentRecipient> findByAssignmentId(Long assignmentId);
    List<AssignmentRecipient> findByAssignmentIdIn(Collection<Long> assignmentIds);
    boolean existsByAssignmentIdAndSourceProvenance(Long assignmentId, String sourceProvenance);
    boolean existsByAssignmentIdAndStudentId(Long assignmentId, Long studentId);
    Optional<AssignmentRecipient> findByAssignmentIdAndStudentId(Long assignmentId, Long studentId);

    @Query("select distinct recipient.assignmentId from AssignmentRecipient recipient where recipient.studentId = :studentId")
    List<Long> findAssignmentIdsByStudentId(@Param("studentId") Long studentId);

    @Query("select recipient.studentId from AssignmentRecipient recipient where recipient.assignmentId = :assignmentId")
    List<Long> findStudentIdsByAssignmentId(@Param("assignmentId") Long assignmentId);

    @Query(value = """
            select count(r.id) as "recipientCount", count(s.id) as "submittedCount"
            from assignments a
            left join assignment_recipients r on r.assignment_id = a.id and r.tenant_id = a.tenant_id
                 and (not :restricted or r.student_id in (:visibleStudentIds))
            left join assignment_submissions s on s.assignment_id = a.id and s.tenant_id = a.tenant_id
                 and s.student_id = r.student_id and s.status <> 'PENDING'
            where a.linked_exam_id = :examId and (
                not :restricted or r.id is not null or exists (
                    select 1 from assignment_class_targets t
                    where t.assignment_id = a.id and t.tenant_id = a.tenant_id and t.class_id in (:classIds)
                )
            )
            group by a.id
            """, nativeQuery = true)
    Optional<SubmissionCountColumns> submissionCountsForExam(@Param("examId") long examId,
            @Param("restricted") boolean restricted, @Param("classIds") List<Long> classIds,
            @Param("visibleStudentIds") List<Long> visibleStudentIds);

    @Query(value = """
            select r.student_id
            from assignments a
            join assignment_recipients r on r.assignment_id = a.id and r.tenant_id = a.tenant_id
            where a.linked_exam_id = :examId and r.student_id is not null
              and (not :restricted or r.student_id in (:visibleStudentIds))
              and not exists (
                  select 1 from assignment_submissions s
                  where s.assignment_id = a.id and s.tenant_id = a.tenant_id
                    and s.student_id = r.student_id and s.status <> 'PENDING'
              )
            order by r.student_id limit :limit
            """, nativeQuery = true)
    List<Long> unsubmittedStudentIdsForExam(@Param("examId") long examId,
            @Param("restricted") boolean restricted, @Param("visibleStudentIds") List<Long> visibleStudentIds,
            @Param("limit") int limit);

    @Query(value = """
            select exists (
                select 1 from assignment_recipients r
                where r.assignment_id = a.id and r.tenant_id = a.tenant_id and r.student_id = :studentId
            )
            from assignments a where a.linked_exam_id = :examId
            """, nativeQuery = true)
    Optional<Boolean> storedRecipientForExam(@Param("examId") long examId, @Param("studentId") long studentId);

    @Query(value = """
            select t.class_id from assignments a
            join assignment_class_targets t on t.assignment_id = a.id and t.tenant_id = a.tenant_id
            where a.linked_exam_id = :examId
            order by t.class_id
            """, nativeQuery = true)
    List<Long> targetClassIdsForExam(@Param("examId") long examId);

    interface SubmissionCountColumns {
        long getRecipientCount();
        long getSubmittedCount();
    }

    String ASSISTANT_SUBMISSION_STATUSES = """
            select recipient.studentId as studentId,
                   case when submission.studentId is null then false else true end as submitted
            from AssignmentRecipient recipient
            left join AssignmentSubmission submission on submission.assignmentId = recipient.assignmentId
                 and submission.studentId = recipient.studentId
                 and submission.status <> com.lumie.assignment.domain.vo.SubmissionStatus.PENDING
            where recipient.assignmentId = :assignmentId
            """;

    @Query(ASSISTANT_SUBMISSION_STATUSES)
    List<AssistantRecipientStatus> findAssistantSubmissionStatuses(@Param("assignmentId") Long assignmentId);

    @Query(ASSISTANT_SUBMISSION_STATUSES + " and recipient.studentId in :visibleStudentIds")
    List<AssistantRecipientStatus> findScopedAssistantSubmissionStatuses(@Param("assignmentId") Long assignmentId,
                                                                         @Param("visibleStudentIds") Collection<Long> visibleStudentIds);

    // Use each transaction's final recorded change as the effective instant for its assignment.
    // The whole transaction is excluded if that instant falls after the requested snapshot.
    String ASSISTANT_HISTORY_START = """
            with included_changes as (
                select event.change_kind, event.student_id, event.present, event.recorded_at, event.event_id
                from assignment_submission_timeline event
                where event.assignment_id = :assignmentId
                and event.recorded_at <= cast(:asOf as timestamptz)
                and cast(:asOf as timestamptz) <= statement_timestamp()
                and not exists (
                    select 1 from assignment_submission_timeline later
                    where later.assignment_id = event.assignment_id
                    and later.write_xid = event.write_xid
                    and later.recorded_at > cast(:asOf as timestamptz)
                )
            ), latest_changes as (
                select distinct on (change_kind, student_id) change_kind, student_id, present
                from included_changes
                where student_id is not null
            """;

    String ASSISTANT_HISTORY_ROSTER_END = """
                order by change_kind, student_id, recorded_at desc, event_id desc
            ), roster as (
                select recipient.student_id, coalesce(submission.present, false) as submitted
                from latest_changes recipient
                left join latest_changes submission
                       on submission.student_id = recipient.student_id and submission.change_kind = 'SUBMITTED'
                where recipient.change_kind = 'RECIPIENT' and recipient.present
            )
            """;

    String ASSISTANT_HISTORY_END = ASSISTANT_HISTORY_ROSTER_END + """
            select roster.student_id as "studentId", coalesce(roster.submitted, false) as submitted
            from included_changes coverage
            left join roster on true
            where coverage.change_kind = 'COVERAGE'
            """;

    @Query(value = ASSISTANT_HISTORY_START + ASSISTANT_HISTORY_END, nativeQuery = true)
    List<AssistantRecipientStatus> findAssistantSubmissionHistory(@Param("assignmentId") Long assignmentId,
                                                                  @Param("asOf") Instant asOf);

    @Query(value = ASSISTANT_HISTORY_START + " and student_id in (:visibleStudentIds)\n" + ASSISTANT_HISTORY_END,
            nativeQuery = true)
    List<AssistantRecipientStatus> findScopedAssistantSubmissionHistory(@Param("assignmentId") Long assignmentId,
                                                                        @Param("asOf") Instant asOf,
                                                                        @Param("visibleStudentIds") Collection<Long> visibleStudentIds);

    @Query(value = ASSISTANT_HISTORY_START + " and false\n" + ASSISTANT_HISTORY_END, nativeQuery = true)
    List<AssistantRecipientStatus> findAssistantHistoryCoverage(@Param("assignmentId") Long assignmentId,
                                                                @Param("asOf") Instant asOf);

    @Query(value = "select id from assignments where linked_exam_id = :examId", nativeQuery = true)
    Optional<Long> assignmentIdForExam(@Param("examId") long examId);

    @Query(value = ASSISTANT_HISTORY_START + ASSISTANT_HISTORY_ROSTER_END + """
            select roster.student_id as "studentId", true as covered
            from (select 1 from included_changes where change_kind = 'COVERAGE' limit 1) coverage
            left join roster on not roster.submitted
            order by roster.student_id limit :limit
            """, nativeQuery = true)
    List<HistoricalUnsubmittedColumns> unsubmittedHistory(@Param("assignmentId") long assignmentId,
            @Param("asOf") Instant asOf, @Param("limit") int limit);

    interface HistoricalUnsubmittedColumns {
        Long getStudentId();
        boolean getCovered();
    }

    interface AssistantRecipientStatus {
        Long getStudentId();
        boolean getSubmitted();
    }

    @Query("select recipient.assignmentId from AssignmentRecipient recipient where recipient.studentId in :studentIds")
    List<Long> findAssignmentIdsByStudentIdIn(@Param("studentIds") Collection<Long> studentIds);
}
