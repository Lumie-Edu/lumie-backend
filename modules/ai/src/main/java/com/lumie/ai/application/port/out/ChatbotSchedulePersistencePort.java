package com.lumie.ai.application.port.out;

import com.lumie.ai.domain.entity.ChatbotSchedule;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ChatbotSchedulePersistencePort {
    record DueSchedule(Long scheduleId, Long conversationId, Long ownerId) {}

    Optional<ChatbotSchedule> findByRequestKey(Long conversationId, Long ownerId, String requestKey);
    Optional<ChatbotSchedule> findOwned(Long scheduleId, Long conversationId, Long ownerId);
    Optional<ChatbotSchedule> lockOwned(Long scheduleId, Long conversationId, Long ownerId);
    long countInConversation(Long conversationId, Long ownerId);
    ChatbotSchedule saveAndFlush(ChatbotSchedule schedule);
    List<DueSchedule> findDue(Instant now, int limit);
}
