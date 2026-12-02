package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.AcademyAssistantSchedule;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AcademyAssistantSchedulePersistencePort {
    record DueSchedule(Long scheduleId, Long conversationId, Long ownerId) {}

    Optional<AcademyAssistantSchedule> findByRequestKey(Long conversationId, Long ownerId, String requestKey);
    Optional<AcademyAssistantSchedule> findOwned(Long scheduleId, Long conversationId, Long ownerId);
    Optional<AcademyAssistantSchedule> lockOwned(Long scheduleId, Long conversationId, Long ownerId);
    long countInConversation(Long conversationId, Long ownerId);
    AcademyAssistantSchedule saveAndFlush(AcademyAssistantSchedule schedule);
    List<DueSchedule> findDue(Instant now, int limit);
}
