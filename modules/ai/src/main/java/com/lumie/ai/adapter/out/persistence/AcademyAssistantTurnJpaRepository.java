package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.domain.entity.AcademyAssistantTurn;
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

    Optional<AcademyAssistantTurn> findByConversationIdAndIdempotencyKey(Long conversationId,
                                                                         String idempotencyKey);

    Page<AcademyAssistantTurn> findAllByConversationIdOrderByCreatedAtDesc(Long conversationId,
                                                                           Pageable pageable);

    List<AcademyAssistantTurn> findTop50ByStatusAndLeaseUntilBeforeOrderByLeaseUntilAsc(
            String status, Instant leaseUntil);

    List<AcademyAssistantTurn> findTop50ByStatusAndDeadlineAtBeforeOrderByDeadlineAtAsc(
            String status, Instant deadlineAt);

    boolean existsByConversationIdAndStatusIn(Long conversationId, Iterable<String> statuses);

    long countByOwnerIdAndCreatedAtAfter(Long ownerId, Instant createdAt);

    long countByOwnerIdAndStatusIn(Long ownerId, Iterable<String> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select turn from AcademyAssistantTurn turn where turn.id = :id")
    Optional<AcademyAssistantTurn> findByIdForUpdate(@Param("id") Long id);
}
