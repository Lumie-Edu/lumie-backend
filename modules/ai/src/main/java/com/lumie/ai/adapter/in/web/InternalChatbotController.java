package com.lumie.ai.adapter.in.web;

import com.lumie.ai.application.service.ChatbotTurnService;
import com.lumie.ai.application.dto.request.LegacyReadArguments;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/chatbot")
public class InternalChatbotController {

    private final ChatbotTurnService turns;

    @PostMapping("/turns/{turnId}/claim")
    public ChatbotTurnService.ClaimResponse claim(
            @PathVariable Long turnId, @Valid @RequestBody ClaimRequest request) {
        return turns.claim(turnId, UUID.fromString(request.eventId()), request.generation());
    }

    @PostMapping("/turns/{turnId}/read")
    public ChatbotTurnService.EvidenceResponse read(
            @PathVariable Long turnId, @Valid @RequestBody ReadRequest request) {
        return turns.read(turnId, request.generation(), request.attemptToken(),
                new ChatbotTurnService.ReadRequest(request.generation(), request.attemptToken(),
                        request.operation(), request.arguments().toServiceArguments(), request.lookupId()));
    }

    @PostMapping("/callback")
    public ChatbotTurnService.CompletionResponse complete(
            @Valid @RequestBody CompletionRequest request) {
        return turns.complete(request.turnId(), new ChatbotTurnService.CompletionRequest(
                request.generation(), request.attemptToken(), request.completionId(), request.outcome(),
                request.evidenceIds(), request.templateCode(), request.message()));
    }

    @PostMapping("/turns/{turnId}/failure")
    public ChatbotTurnService.CompletionResponse fail(
            @PathVariable Long turnId, @Valid @RequestBody FailureRequest request) {
        return turns.fail(turnId, UUID.fromString(request.eventId()), request.generation());
    }

    public record ClaimRequest(@NotBlank String eventId, @NotNull Integer generation) {}

    public record ReadRequest(@NotNull Integer generation, @NotBlank String attemptToken,
                              @NotBlank String operation, @NotNull @Valid LegacyReadArguments arguments,
                              @NotBlank @Size(max = 128) String lookupId) {}

    public record CompletionRequest(@NotNull Long turnId, @NotNull Integer generation,
                                   @NotBlank String attemptToken, @NotBlank String completionId,
                                   @NotBlank String outcome, List<String> evidenceIds,
                                   @NotBlank String templateCode, @Size(max = 300) String message) {}

    public record FailureRequest(@NotBlank String eventId, @NotNull Integer generation,
                                 @NotBlank String errorCode) {}
}
