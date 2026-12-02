package com.lumie.ai.adapter.in.web;

import com.lumie.ai.application.service.ChatbotMessageService;
import com.lumie.ai.application.service.ChatbotTurnService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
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
    private final ChatbotMessageService messages;
    private final boolean enabled;

    public ChatbotController(
            ChatbotTurnService turns,
            ChatbotMessageService messages,
            @Value("${lumie.ai.chatbot.enabled:false}") boolean enabled) {
        this.turns = turns;
        this.messages = messages;
        this.enabled = enabled;
    }

    @PostMapping("/conversations")
    @ApiResponse(responseCode = "201", description = "Created",
            headers = @Header(name = "Location", schema = @Schema(type = "string", format = "uri-reference")))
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

    @GetMapping("/conversations/{conversationId}")
    public ResponseEntity<ChatbotTurnService.ConversationResponse> getConversation(@PathVariable Long conversationId) {
        requireEnabled();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(turns.getConversation(conversationId));
    }

    @DeleteMapping("/conversations/{conversationId}")
    @ApiResponse(responseCode = "204", description = "No Content", content = @Content)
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
    @ApiResponse(responseCode = "200", description = "Completed")
    @ApiResponse(responseCode = "202", description = "Accepted",
            headers = @Header(name = "Location", schema = @Schema(type = "string", format = "uri-reference")))
    public ResponseEntity<ChatbotTurnService.TurnResponse> createTurn(
            @PathVariable Long conversationId,
            @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true)
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody TurnRequest request) {
        requireEnabled();
        var turn = messages.submit(conversationId, idempotencyKey, request.message(), request.selectionHandle());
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
    @ApiResponse(responseCode = "200", description = "Completed")
    @ApiResponse(responseCode = "202", description = "Accepted",
            headers = @Header(name = "Location", schema = @Schema(type = "string", format = "uri-reference")))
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
