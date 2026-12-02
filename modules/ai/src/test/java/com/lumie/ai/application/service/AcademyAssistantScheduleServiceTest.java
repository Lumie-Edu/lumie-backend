package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.port.out.AcademyAssistantConversationPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantSchedulePersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantSchedulePersistencePort.DueSchedule;
import com.lumie.ai.application.port.out.AcademyAssistantTurnPersistencePort;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantSchedule;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.vo.WeeklyAssistantReminder;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class AcademyAssistantScheduleServiceTest {
    private static final long OWNER_ID = 12;
    private static final long CONVERSATION_ID = 20;
    private static final long SCHEDULE_ID = 32;
    private static final String IDEMPOTENCY_KEY = "fixture-schedule";
    private static final WeeklyAssistantReminder REMINDER = new WeeklyAssistantReminder(1, 9, 30, "일정을 확인해요");
    private final Instant dueAt = Instant.parse("2026-11-30T00:30:00Z");
    private final AcademyAssistantConversation conversation =
            new AcademyAssistantConversation(OWNER_ID, "fixture-conversation", Instant.now().plusSeconds(86400 * 90L));
    private final AcademyAssistantSchedule schedule = new AcademyAssistantSchedule(
            CONVERSATION_ID, OWNER_ID, IDEMPOTENCY_KEY, REMINDER, dueAt);

    private final AcademyAssistantConversationPersistencePort conversations =
            mock(AcademyAssistantConversationPersistencePort.class);
    private final AcademyAssistantSchedulePersistencePort schedules =
            mock(AcademyAssistantSchedulePersistencePort.class);
    private final AcademyAssistantTurnPersistencePort turns = mock(AcademyAssistantTurnPersistencePort.class);
    private final SemanticAuthorizationService authorization = mock(SemanticAuthorizationService.class);
    private final AcademyAssistantScheduleService service = new AcademyAssistantScheduleService(
            conversations, schedules, turns, authorization, new ObjectMapper());

    @BeforeEach
    void setupConversation() {
        TenantContextHolder.setTenant("fixture-academy");
        TenantContextHolder.setTenantId(10L);
        UserContextHolder.setUserId(OWNER_ID);
        ReflectionTestUtils.setField(conversation, "id", CONVERSATION_ID);
        ReflectionTestUtils.setField(schedule, "id", SCHEDULE_ID);
        when(conversations.findByIdAndOwnerIdForUpdate(CONVERSATION_ID, OWNER_ID))
                .thenReturn(Optional.of(conversation));
        when(schedules.lockOwned(SCHEDULE_ID, CONVERSATION_ID, OWNER_ID)).thenReturn(Optional.of(schedule));
    }

    @AfterEach
    void clearActor() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
    }

    @Test
    void replaysSameRegistrationWithoutWritingAndRejectsAChangedUseOfItsKey() {
        when(schedules.findByRequestKey(CONVERSATION_ID, OWNER_ID, IDEMPOTENCY_KEY)).thenReturn(Optional.of(schedule));
        var repeated = service.create(CONVERSATION_ID, IDEMPOTENCY_KEY, REMINDER);
        assertThat(repeated.duplicate()).isTrue();
        assertThat(repeated.schedule().scheduleId()).isEqualTo(SCHEDULE_ID);
        assertThatExceptionOfType(AiException.class)
                .isThrownBy(() -> service.create(CONVERSATION_ID, IDEMPOTENCY_KEY,
                        new WeeklyAssistantReminder(1, 9, 45, "일정을 확인해요")))
                .satisfies(error -> assertThat(error.getErrorCode()).isEqualTo(AiErrorCode.CONVERSATION_STATE_CONFLICT));
        verify(schedules, never()).saveAndFlush(any());
    }

    @Test
    void aNewRegistrationStoresTheCurrentOwnerAndMaterializesTheNextSlot() {
        when(schedules.saveAndFlush(any())).thenAnswer(call -> {
            var created = call.getArgument(0, AcademyAssistantSchedule.class);
            ReflectionTestUtils.setField(created, "id", SCHEDULE_ID);
            return created;
        });

        var result = service.create(CONVERSATION_ID, IDEMPOTENCY_KEY, REMINDER);
        assertThat(result.duplicate()).isFalse();
        assertThat(result.schedule().scheduleId()).isEqualTo(SCHEDULE_ID);
        var capture = ArgumentCaptor.forClass(AcademyAssistantSchedule.class);
        verify(schedules).saveAndFlush(capture.capture());
        assertThat(capture.getValue().getOwnerId()).isEqualTo(OWNER_ID);
        assertThat(capture.getValue().getConversationId()).isEqualTo(CONVERSATION_ID);
        assertThat(capture.getValue().getNextRunAt()).isAfter(Instant.now());
        verify(turns, never()).saveAndFlush(any());
    }

    @Test
    void missingAndForeignConversationsAreNotFound() {
        assertThatExceptionOfType(AiException.class)
                .isThrownBy(() -> service.get(CONVERSATION_ID, SCHEDULE_ID))
                .satisfies(error -> assertThat(error.getErrorCode()).isEqualTo(AiErrorCode.SCHEDULED_TASK_NOT_FOUND));
    }

    @Test
    void cancellingTwiceAndRetryingOldCreationNeverReactivatesTheSchedule() {
        when(schedules.findByRequestKey(CONVERSATION_ID, OWNER_ID, IDEMPOTENCY_KEY)).thenReturn(Optional.of(schedule));

        service.cancel(CONVERSATION_ID, SCHEDULE_ID);
        Instant cancelled = schedule.getCancelledAt();
        service.cancel(CONVERSATION_ID, SCHEDULE_ID);
        assertThat(schedule.getCancelledAt()).isEqualTo(cancelled).isNotNull();
        assertThat(service.create(CONVERSATION_ID, IDEMPOTENCY_KEY, REMINDER).schedule().cancelledAt())
                .isEqualTo(cancelled);
        assertThat(service.dispatch(new DueSchedule(SCHEDULE_ID, CONVERSATION_ID, OWNER_ID), dueAt)).isFalse();
        verify(turns, never()).saveAndFlush(any());
    }

    @Test
    void rechecksActorAndDoesNotDeliverAfterRevocation() {
        when(authorization.isActiveActor(OWNER_ID)).thenReturn(false);
        assertThat(service.dispatch(new DueSchedule(SCHEDULE_ID, CONVERSATION_ID, OWNER_ID), dueAt)).isFalse();
        assertThat(schedule.getCancelledAt()).isEqualTo(dueAt);
        verify(turns, never()).saveAndFlush(any());
    }

    @Test
    void expiredConversationStopsTheScheduleWithoutDelivery() {
        conversation.renewExpiration(dueAt.minusSeconds(1));
        when(authorization.isActiveActor(OWNER_ID)).thenReturn(true);
        assertThat(service.dispatch(new DueSchedule(SCHEDULE_ID, CONVERSATION_ID, OWNER_ID), dueAt)).isFalse();
        assertThat(schedule.getCancelledAt()).isEqualTo(dueAt);
        verify(turns, never()).saveAndFlush(any());
    }

    @Test
    void repeatedDueDispatchAppendsOneCompletedLiteralAssistantTurn() {
        var originalExpiry = dueAt.plusSeconds(120);
        conversation.renewExpiration(originalExpiry);
        when(authorization.isActiveActor(OWNER_ID)).thenReturn(true);
        var occurrence = new DueSchedule(SCHEDULE_ID, CONVERSATION_ID, OWNER_ID);

        assertThat(service.dispatch(occurrence, dueAt)).isTrue();
        assertThat(service.dispatch(occurrence, dueAt)).isFalse();
        var captured = ArgumentCaptor.forClass(AcademyAssistantTurn.class);
        verify(turns).saveAndFlush(captured.capture());
        assertThat(captured.getValue().getStatus()).isEqualTo("COMPLETED");
        assertThat(captured.getValue().isScheduledReminder()).isTrue();
        assertThat(captured.getValue().getResponseJson().path("text").asText()).contains(REMINDER.text());
        assertThat(schedule.getLastDeliveredAt()).isEqualTo(dueAt);
        assertThat(schedule.getNextRunAt()).isEqualTo(Instant.parse("2026-12-07T00:30:00Z"));
        assertThat(conversation.getContextVersion()).isZero();
        assertThat(conversation.getExpiresAt()).isEqualTo(originalExpiry);
    }
}
