package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.ChatbotConfirmationCommand;
import com.lumie.ai.application.service.ChatbotTurnService.TurnResponse;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ChatbotMessageService {

    private final ChatbotTurnService turns;
    private final ChatbotScheduleConfirmation schedules;
    private final ChatbotStaffTerminationConfirmation staff;
    private final ChatbotClassEnrollmentConfirmation enrollments;
    private final ChatbotAnnouncementPublicationConfirmation announcements;
    private final ChatbotReportConfirmation reports;

    public TurnResponse submit(Long conversationId, String key, String message, String selectionHandle) {
        var command = ChatbotConfirmationCommand.parse(message);
        if (command.isPresent()) {
            if (selectionHandle != null) throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID);
            var approval = command.orElseThrow();
            var previewId = approval.previewId();
            return switch (approval.action()) {
                case SCHEDULE -> schedules.confirm(conversationId, key, previewId);
                case TERMINATE_STAFF -> staff.confirm(conversationId, key, previewId);
                case ENROLL_STUDENT -> enrollments.confirm(conversationId, key, previewId);
                case PUBLISH_ANNOUNCEMENT -> announcements.confirm(conversationId, key, previewId);
                case GENERATE_REPORT -> reports.confirm(conversationId, key, previewId);
            };
        }
        if (selectionHandle == null) {
            var report = reports.recover(conversationId, key, message);
            if (report.isPresent()) return report.orElseThrow();
        }
        return turns.createTurn(conversationId, key, message, selectionHandle);
    }
}
