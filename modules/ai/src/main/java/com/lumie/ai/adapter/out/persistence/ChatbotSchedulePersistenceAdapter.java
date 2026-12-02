package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.application.port.out.ChatbotSchedulePersistencePort;
import com.lumie.ai.domain.entity.ChatbotSchedule;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ChatbotSchedulePersistenceAdapter implements ChatbotSchedulePersistencePort {
    private final ChatbotScheduleJpaRepository repository;

    @Override
    public Optional<ChatbotSchedule> findByRequestKey(Long conversationId, Long ownerId, String requestKey) {
        return repository.findByConversationIdAndOwnerIdAndRequestKey(conversationId, ownerId, requestKey);
    }

    @Override
    public Optional<ChatbotSchedule> findOwned(Long scheduleId, Long conversationId, Long ownerId) {
        return repository.findByIdAndConversationIdAndOwnerId(scheduleId, conversationId, ownerId);
    }

    @Override
    public Optional<ChatbotSchedule> lockOwned(Long scheduleId, Long conversationId, Long ownerId) {
        return repository.lockOwned(scheduleId, conversationId, ownerId);
    }

    @Override
    public long countInConversation(Long conversationId, Long ownerId) {
        return repository.countByConversationIdAndOwnerId(conversationId, ownerId);
    }

    @Override
    public ChatbotSchedule saveAndFlush(ChatbotSchedule schedule) {
        return repository.saveAndFlush(schedule);
    }

    @Override
    public List<DueSchedule> findDue(Instant now, int limit) {
        return repository.findDue(now, PageRequest.of(0, limit)).stream()
                .map(row -> new DueSchedule(row.getScheduleId(), row.getConversationId(), row.getOwnerId()))
                .toList();
    }
}
