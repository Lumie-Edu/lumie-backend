package com.lumie.ai.adapter.in.web;

import com.lumie.ai.application.service.ChatbotScheduleService;
import com.lumie.ai.application.service.ChatbotScheduleService.ScheduleView;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.vo.WeeklyChatbotReminder;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(ChatbotScheduleController.PATH)
@PreAuthorize("hasAnyRole('OWNER', 'MANAGER', 'INSTRUCTOR')")
public class ChatbotScheduleController {
    static final String PATH = "/v1/chatbot/conversations/{conversationId}/schedules";
    private final ChatbotScheduleService schedules;
    private final boolean enabled;

    public ChatbotScheduleController(
            ChatbotScheduleService schedules,
            @Value("${lumie.ai.chatbot.enabled:false}") boolean enabled) {
        this.schedules = schedules;
        this.enabled = enabled;
    }

    @PostMapping
    @ApiResponse(responseCode = "200", description = "Existing schedule")
    @ApiResponse(responseCode = "201", description = "Created",
            headers = @Header(name = "Location", schema = @Schema(type = "string", format = "uri-reference")))
    public ResponseEntity<ScheduleView> create(
            @PathVariable Long conversationId,
            @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true)
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody ScheduleRequest request) {
        requireEnabled();
        var registration = schedules.create(conversationId, idempotencyKey,
                new WeeklyChatbotReminder(request.dayOfWeek(), request.hour(), request.minute(), request.text()));
        var view = registration.schedule();
        if (registration.duplicate()) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
        }
        var location = URI.create(PATH.replace("{conversationId}", conversationId.toString()) + "/" + view.scheduleId());
        return ResponseEntity.created(location).cacheControl(CacheControl.noStore()).body(view);
    }

    @GetMapping("/{scheduleId}")
    public ResponseEntity<ScheduleView> get(@PathVariable Long conversationId, @PathVariable Long scheduleId) {
        requireEnabled();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(schedules.get(conversationId, scheduleId));
    }

    @DeleteMapping("/{scheduleId}")
    @ApiResponse(responseCode = "204", description = "No Content", content = @Content)
    public ResponseEntity<Void> cancel(@PathVariable Long conversationId, @PathVariable Long scheduleId) {
        requireEnabled();
        schedules.cancel(conversationId, scheduleId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private void requireEnabled() {
        if (!enabled) throw new AiException(AiErrorCode.SCHEDULED_TASK_NOT_FOUND);
    }

    public record ScheduleRequest(@NotNull @Min(1) @Max(7) Integer dayOfWeek,
                                  @NotNull @Min(0) @Max(23) Integer hour,
                                  @NotNull @Min(0) @Max(59) Integer minute,
                                  @NotBlank @Size(max = 500) String text) {}
}
