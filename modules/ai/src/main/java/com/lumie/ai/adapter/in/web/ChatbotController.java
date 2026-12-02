package com.lumie.ai.adapter.in.web;

import com.lumie.ai.application.service.ChatbotScheduleConfirmation;
import com.lumie.ai.application.service.ChatbotStaffTerminationConfirmation;
import com.lumie.ai.application.service.ChatbotTurnService;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.vo.ScheduleConfirmationCommand;
import com.lumie.ai.domain.vo.StaffTerminationConfirmationCommand;
import com.lumie.ai.domain.vo.ClassEnrollmentConfirmationCommand;
import com.lumie.ai.domain.vo.AnnouncementPublicationConfirmationCommand;
import com.lumie.ai.application.service.ChatbotAnnouncementPublicationConfirmation;
import com.lumie.ai.application.service.ChatbotClassEnrollmentConfirmation;
import com.lumie.ai.application.service.ChatbotReportConfirmation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import java.net.URI;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/chatbot")
@PreAuthorize("hasAnyRole('OWNER', 'MANAGER', 'INSTRUCTOR')")
public class ChatbotController {

    private final ChatbotTurnService turns;
    private final ChatbotScheduleConfirmation scheduleConfirmation;
    private final ChatbotStaffTerminationConfirmation staffTerminationConfirmation;
    private final ChatbotClassEnrollmentConfirmation classEnrollmentConfirmation;
    private final ChatbotReportConfirmation reportConfirmation;
    private final ChatbotAnnouncementPublicationConfirmation announcementPublication;
    private final boolean enabled;

    public ChatbotController(
            ChatbotTurnService turns,
            ChatbotScheduleConfirmation scheduleConfirmation,
            ChatbotStaffTerminationConfirmation staffTerminationConfirmation,
            ChatbotClassEnrollmentConfirmation classEnrollmentConfirmation,
            ChatbotReportConfirmation reportConfirmation,
            ChatbotAnnouncementPublicationConfirmation announcementPublication,
            @Value("${lumie.ai.chatbot.enabled:false}") boolean enabled) {
        this.turns = turns;
        this.scheduleConfirmation = scheduleConfirmation;
        this.staffTerminationConfirmation = staffTerminationConfirmation;
        this.classEnrollmentConfirmation = classEnrollmentConfirmation;
        this.reportConfirmation = reportConfirmation;
        this.announcementPublication = announcementPublication;
        this.enabled = enabled;
    }

    @PostMapping("/conversations")
    public ResponseEntity<ChatbotTurnService.ConversationResponse> createConversation(
            @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true)
            @RequestHeader("Idempotency-Key") String creationKey) {
        requireEnabled();
        var conversation = turns.createConversation(creationKey);
        return ResponseEntity.created(URI.create("/v1/chatbot/conversations/" + conversation.conversationId()))
                .cacheControl(CacheControl.noStore())
                .body(conversation);
    }

    @GetMapping("/conversations")
    public ResponseEntity<ChatbotTurnService.ConversationPage> listConversations(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        requireEnabled();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(turns.listConversations(page, size));
    }

    @DeleteMapping("/conversations/{conversationId}")
    public ResponseEntity<Void> deleteConversation(@PathVariable Long conversationId) {
        requireEnabled();
        turns.deleteConversation(conversationId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/conversations/{conversationId}/turns")
    public ResponseEntity<ChatbotTurnService.TurnPage> listTurns(
            @PathVariable Long conversationId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        requireEnabled();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(turns.listTurns(conversationId, page, size));
    }

    @PostMapping("/conversations/{conversationId}/turns")
    public ResponseEntity<ChatbotTurnService.TurnResponse> createTurn(
            @PathVariable Long conversationId,
            @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true)
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody TurnRequest request) {
        requireEnabled();
        var command = ScheduleConfirmationCommand.parse(request.message());
        var staffApproval = StaffTerminationConfirmationCommand.parse(request.message());
        var enrollmentApproval = ClassEnrollmentConfirmationCommand.parse(request.message());
        var noticeApproval = AnnouncementPublicationConfirmationCommand.parse(request.message());
        if ((command.isPresent() || staffApproval.isPresent() || enrollmentApproval.isPresent() || noticeApproval.isPresent())
                && request.selectionHandle() != null) {
            throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID);
        }
        ChatbotTurnService.TurnResponse turn;
        if (noticeApproval.isPresent()) {
            turn = announcementPublication.confirm(conversationId, idempotencyKey, noticeApproval.orElseThrow());
        } else if (enrollmentApproval.isPresent()) {
            turn = classEnrollmentConfirmation.confirm(conversationId, idempotencyKey, enrollmentApproval.orElseThrow());
        } else if (staffApproval.isPresent()) {
            turn = staffTerminationConfirmation.confirm(conversationId, idempotencyKey, staffApproval.orElseThrow());
        } else if (command.isPresent()) {
            turn = scheduleConfirmation.confirm(conversationId, idempotencyKey, command.orElseThrow());
        } else {
            var report = request.selectionHandle() == null
                    ? reportConfirmation.handle(conversationId, idempotencyKey, request.message())
                    : java.util.Optional.<ChatbotTurnService.TurnResponse>empty();
            turn = report.orElseGet(() -> turns.createTurn(
                    conversationId, idempotencyKey, request.message(), request.selectionHandle()));
        }
        URI location = URI.create("/v1/chatbot/conversations/" + conversationId + "/turns/" + turn.turnId());
        HttpStatus status = "COMPLETED".equals(turn.status())
                ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status)
                .location(location)
                .cacheControl(CacheControl.noStore())
                .body(turn);
    }

    @GetMapping("/conversations/{conversationId}/turns/{turnId}")
    public ResponseEntity<ChatbotTurnService.TurnResponse> getTurn(
            @PathVariable Long conversationId, @PathVariable Long turnId) {
        requireEnabled();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(turns.getTurn(conversationId, turnId));
    }

    @PostMapping("/conversations/{conversationId}/turns/{turnId}/retry")
    public ResponseEntity<ChatbotTurnService.TurnResponse> retryTurn(
            @PathVariable Long conversationId,
            @PathVariable Long turnId,
            @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true)
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        requireEnabled();
        var turn = turns.retryTurn(conversationId, turnId, idempotencyKey);
        URI location = URI.create("/v1/chatbot/conversations/" + conversationId + "/turns/" + turnId);
        return ResponseEntity.status(turn.duplicate() && "COMPLETED".equals(turn.status())
                        ? HttpStatus.OK : HttpStatus.ACCEPTED)
                .location(location)
                .cacheControl(CacheControl.noStore())
                .body(turn);
    }

    private void requireEnabled() {
        if (!enabled) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    public record TurnRequest(@NotBlank @Size(max = 2000) String message,
                              @Size(max = 128) String selectionHandle) {}
}
