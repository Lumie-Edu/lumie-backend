package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.domain.entity.AcademyAssistantSchedule;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AcademyAssistantScheduleJpaRepository extends JpaRepository<AcademyAssistantSchedule, Long> {
    Optional<AcademyAssistantSchedule> findByConversationIdAndOwnerIdAndRequestKey(
            Long conversationId, Long ownerId, String requestKey);

    Optional<AcademyAssistantSchedule> findByIdAndConversationIdAndOwnerId(
            Long scheduleId, Long conversationId, Long ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select s from AcademyAssistantSchedule s
            where s.id = :scheduleId and s.conversationId = :conversationId and s.ownerId = :ownerId
            """)
    Optional<AcademyAssistantSchedule> lockOwned(@Param("scheduleId") Long scheduleId,
                                               @Param("conversationId") Long conversationId,
                                               @Param("ownerId") Long ownerId);

    long countByConversationIdAndOwnerId(Long conversationId, Long ownerId);

    interface DueScheduleView {
        Long getScheduleId();
        Long getConversationId();
        Long getOwnerId();
    }

    @Query("""
            select s.id as scheduleId, s.conversationId as conversationId, s.ownerId as ownerId
            from AcademyAssistantSchedule s
            where s.cancelledAt is null and s.nextRunAt <= :now
            order by s.nextRunAt, s.id
            """)
    List<DueScheduleView> findDue(@Param("now") Instant now, Pageable pageable);
}
