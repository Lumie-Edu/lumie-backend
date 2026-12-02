package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.ai.domain.entity.AcademyAssistantTurn.Origin;
import java.util.Optional;
import java.time.Instant;
import java.util.List;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AcademyAssistantTurnJpaRepository extends JpaRepository<AcademyAssistantTurn, Long> {
    String RETENTION_ELIGIBLE = "((t.status = 'COMPLETED' AND ((t.evidence_json->>'semanticVersion' = '2' "
            + "AND t.evidence_json->>'documentType' IS DISTINCT FROM 'output_authorization') OR t.attempt_token IS NOT NULL)) "
            + "OR (t.status = 'FAILED' AND (t.evidence_json IS NOT NULL OR t.attempt_token IS NOT NULL)) "
            + "OR (t.status IN ('PENDING','PROCESSING') AND t.deadline_at <= :now "
            + "AND (t.evidence_json IS NOT NULL OR t.attempt_token IS NOT NULL)))";
    @Query(value="SELECT t.id FROM academy_assistant_turns t WHERE t.conversation_id = :conversationId AND "
            + RETENTION_ELIGIBLE + " ORDER BY t.id LIMIT :limit",nativeQuery=true)
    List<Long> findObsoleteIds(@Param("conversationId") Long conversationId,@Param("now") Instant now,@Param("limit") int limit);

    interface TurnIdentityView {
        Long getConversationId();
        Long getOwnerId();
    }
    @Query("select turn.conversation.id as conversationId, turn.ownerId as ownerId from AcademyAssistantTurn turn where turn.id = :id")
    Optional<TurnIdentityView> findIdentityById(@Param("id") Long id);
    interface ExpiredTurnView extends TurnIdentityView { Long getTurnId(); }
    @Query("select turn.id as turnId, turn.conversation.id as conversationId, turn.ownerId as ownerId "
            + "from AcademyAssistantTurn turn where "
            + "(turn.status = 'PROCESSING' and turn.leaseUntil <= :now) "
            + "or (turn.status in ('PENDING','PROCESSING') and turn.deadlineAt <= :now) "
            + "order by turn.conversation.id, turn.id")
    List<ExpiredTurnView> findExpiredIdentities(@Param("now") Instant now,Pageable pageable);

    Optional<AcademyAssistantTurn> findByConversationIdAndIdempotencyKey(Long conversationId,
                                                                         String idempotencyKey);

    Page<AcademyAssistantTurn> findAllByConversationIdOrderByCreatedAtDesc(Long conversationId,
                                                                           Pageable pageable);

    List<AcademyAssistantTurn> findTop50ByStatusAndLeaseUntilBeforeOrderByLeaseUntilAsc(
            String status, Instant leaseUntil);

    List<AcademyAssistantTurn> findTop50ByStatusAndDeadlineAtBeforeOrderByDeadlineAtAsc(
            String status, Instant deadlineAt);

    boolean existsByConversationIdAndStatusIn(Long conversationId, Iterable<String> statuses);

    @Query(value = """
            SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(
                concat('academy-assistant-admission:', :tenantId, ':', :ownerId), 0))
            """, nativeQuery = true)
    Integer lockAdmission(@Param("tenantId") long tenantId, @Param("ownerId") long ownerId);

    long countByOwnerIdAndCreatedAtAfterAndOriginNot(Long ownerId, Instant createdAt, Origin origin);

    Optional<AcademyAssistantTurn> findFirstByConversationIdAndOwnerIdAndOriginNotOrderByCreatedAtDescIdDesc(
            Long conversationId, Long ownerId, Origin origin);

    long countByOwnerIdAndStatusIn(Long ownerId, Iterable<String> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select turn from AcademyAssistantTurn turn where turn.id = :id")
    Optional<AcademyAssistantTurn> findByIdForUpdate(@Param("id") Long id);
}
