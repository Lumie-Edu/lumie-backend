package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.port.out.ChatbotConversationPersistencePort;
import com.lumie.ai.application.port.out.ChatbotSchedulePersistencePort;
import com.lumie.ai.application.port.out.ChatbotSchedulePersistencePort.DueSchedule;
import com.lumie.ai.application.port.out.ChatbotTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotSchedule;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.entity.ChatbotTurn.Origin;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.vo.WeeklyChatbotReminder;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ChatbotScheduleService {
    private static final int MAX_REGISTRATIONS_PER_CONVERSATION = 100;
    private static final int DUE_BATCH_SIZE = 20;
    private static final String REMINDER_TITLE = "예약 알림";

    private final ChatbotConversationPersistencePort conversations;
    private final ChatbotSchedulePersistencePort schedules;
    private final ChatbotTurnPersistencePort turns;
    private final SemanticAuthorizationService authorization;
    private final ObjectMapper mapper;

    @Transactional
    public Registration create(Long conversationId, String idempotencyKey, WeeklyChatbotReminder reminder) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID, "유효한 Idempotency-Key가 필요합니다.");
        }
        Long ownerId = currentActor();
        Instant now = Instant.now();
        requireOpenConversation(conversations.findByIdAndOwnerIdForUpdate(conversationId, ownerId).orElse(null), now);

        var existing = schedules.findByRequestKey(conversationId, ownerId, idempotencyKey);
        if (existing.isPresent()) {
            var stored = existing.orElseThrow();
            if (!stored.reminder().equals(reminder)) {
                throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "이 예약 요청 키는 다른 값에 사용되었습니다.");
            }
            return new Registration(ScheduleView.from(stored), true);
        }
        if (schedules.countInConversation(conversationId, ownerId) >= MAX_REGISTRATIONS_PER_CONVERSATION) {
            throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT, "한 대화에 등록할 수 있는 예약 한도에 도달했습니다.");
        }

        var schedule = schedules.saveAndFlush(
                new ChatbotSchedule(conversationId, ownerId, idempotencyKey, reminder, reminder.nextAfter(now)));
        return new Registration(ScheduleView.from(schedule), false);
    }

    @Transactional(readOnly = true)
    public ScheduleView get(Long conversationId, Long scheduleId) {
        Long ownerId = currentActor();
        requireOpenConversation(conversations.findByIdAndOwnerId(conversationId, ownerId).orElse(null), Instant.now());
        return schedules.findOwned(scheduleId, conversationId, ownerId)
                .map(ScheduleView::from).orElseThrow(ChatbotScheduleService::notFound);
    }

    @Transactional
    public void cancel(Long conversationId, Long scheduleId) {
        Long ownerId = currentActor();
        Instant now = Instant.now();
        requireOpenConversation(conversations.findByIdAndOwnerIdForUpdate(conversationId, ownerId).orElse(null), now);
        schedules.lockOwned(scheduleId, conversationId, ownerId)
                .orElseThrow(ChatbotScheduleService::notFound).cancel(now);
    }

    @Transactional(readOnly = true)
    public List<DueSchedule> due(Instant now) {
        TenantContextHolder.getRequiredTenantId();
        return schedules.findDue(now, DUE_BATCH_SIZE);
    }

    @Transactional
    public boolean dispatch(DueSchedule occurrence, Instant now) {
        TenantContextHolder.getRequiredTenantId();
        var conversation = conversations.findByIdAndOwnerIdForUpdate(occurrence.conversationId(), occurrence.ownerId());
        if (conversation.isEmpty()) return false;
        var candidate = schedules.lockOwned(occurrence.scheduleId(), occurrence.conversationId(), occurrence.ownerId());
        if (candidate.isEmpty() || !candidate.orElseThrow().isDue(now)) return false;

        var schedule = candidate.orElseThrow();
        var destination = conversation.orElseThrow();
        if (!destination.getExpiresAt().isAfter(now) || !authorization.isActiveActor(occurrence.ownerId())) {
            schedule.cancel(now);
            return false;
        }

        // Delivery and advancing the next occurrence share a transaction and both row locks.
        // No model call, external transport, or dialogue state change is needed for literal reminders.
        var response = mapper.createObjectNode().put("templateCode", "scheduled_reminder")
                .put("text", "예약 알림: " + schedule.reminder().text());
        var turn = new ChatbotTurn(destination, occurrence.ownerId(), UUID.randomUUID().toString(),
                ChatbotTurnService.fingerprint(REMINDER_TITLE), REMINDER_TITLE, null, now);
        turn.completeScheduleOutput(Origin.SCHEDULE_DELIVERY, response, now);
        turns.saveAndFlush(turn);
        schedule.markDelivered(now);
        return true;
    }

    private Long currentActor() {
        Long ownerId = UserContextHolder.getRequiredUserId();
        authorization.requireActiveActor(ownerId);
        return ownerId;
    }

    private static void requireOpenConversation(ChatbotConversation conversation, Instant now) {
        if (conversation == null || !conversation.getExpiresAt().isAfter(now)) throw notFound();
    }

    private static AiException notFound() {
        return new AiException(AiErrorCode.SCHEDULED_TASK_NOT_FOUND);
    }

    public record Registration(ScheduleView schedule, boolean duplicate) {}

    public record ScheduleView(Long scheduleId, Long conversationId, int dayOfWeek, int hour, int minute,
                               String text, String timeZone, Instant nextRunAt, Instant lastDeliveredAt,
                               Instant cancelledAt) {
        private static ScheduleView from(ChatbotSchedule schedule) {
            var reminder = schedule.reminder();
            return new ScheduleView(schedule.getId(), schedule.getConversationId(), reminder.dayOfWeek(),
                    reminder.hour(), reminder.minute(), reminder.text(), WeeklyChatbotReminder.ZONE_ID,
                    schedule.getCancelledAt() == null ? schedule.getNextRunAt() : null,
                    schedule.getLastDeliveredAt(), schedule.getCancelledAt());
        }
    }
}
