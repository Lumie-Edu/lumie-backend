package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.ChatbotConfirmationCommand.Action;
import com.lumie.ai.application.service.ChatbotTurnService.TurnResponse;
import com.lumie.ai.domain.exception.AiException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatbotMessageServiceTest {

    private final ChatbotTurnService turns = mock(ChatbotTurnService.class);
    private final ChatbotScheduleConfirmation schedules = mock(ChatbotScheduleConfirmation.class);
    private final ChatbotStaffTerminationConfirmation staff = mock(ChatbotStaffTerminationConfirmation.class);
    private final ChatbotClassEnrollmentConfirmation enrollment = mock(ChatbotClassEnrollmentConfirmation.class);
    private final ChatbotAnnouncementPublicationConfirmation announcements = mock(ChatbotAnnouncementPublicationConfirmation.class);
    private final ChatbotReportConfirmation reports = mock(ChatbotReportConfirmation.class);
    private final ChatbotMessageService messages = new ChatbotMessageService(turns, schedules, staff, enrollment, announcements, reports);
    private final TurnResponse response = mock(TurnResponse.class);

    @ParameterizedTest
    @EnumSource(Action.class)
    void routesEachApprovalAndNeverQueuesItAsAQuestion(Action action) {
        var previewId = UUID.randomUUID();
        switch (action) {
            case SCHEDULE -> when(schedules.confirm(1L, "key", previewId)).thenReturn(response);
            case TERMINATE_STAFF -> when(staff.confirm(1L, "key", previewId)).thenReturn(response);
            case ENROLL_STUDENT -> when(enrollment.confirm(1L, "key", previewId)).thenReturn(response);
            case PUBLISH_ANNOUNCEMENT -> when(announcements.confirm(1L, "key", previewId)).thenReturn(response);
            case GENERATE_REPORT -> when(reports.confirm(1L, "key", previewId)).thenReturn(response);
        }

        assertThat(messages.submit(1L, "key", action.message(previewId), null)).isSameAs(response);
        verifyNoInteractions(turns);
    }

    @Test
    void rejectsCombiningASelectionWithAnApproval() {
        assertThatThrownBy(() -> messages.submit(1L, "key", Action.SCHEDULE.message(UUID.randomUUID()), "selection"))
                .isInstanceOf(AiException.class);
        verifyNoInteractions(turns, schedules);
    }

    @Test
    void returnsAnExistingReportReceiptWithoutQueuingAnotherTurn() {
        when(reports.recover(1L, "key", "복구 요청")).thenReturn(Optional.of(response));
        assertThat(messages.submit(1L, "key", "복구 요청", null)).isSameAs(response);
        verifyNoInteractions(turns);
    }

    @Test
    void queuesOrdinaryMessagesAndLeavesSelectionsForTurnAdmission() {
        when(turns.createTurn(1L, "key", "질문", "selection")).thenReturn(response);
        assertThat(messages.submit(1L, "key", "질문", "selection")).isSameAs(response);
        verifyNoInteractions(reports);

        when(reports.recover(1L, "key", "질문")).thenReturn(Optional.empty());
        when(turns.createTurn(1L, "key", "질문", null)).thenReturn(response);
        assertThat(messages.submit(1L, "key", "질문", null)).isSameAs(response);
    }
}
