package com.lumie.ai.adapter.in.web;

import com.lumie.ai.application.dto.request.SemanticTurnRequests.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.service.SemanticExecutionService;
import com.lumie.ai.application.service.ChatbotOperationTelemetry;
import com.lumie.ai.application.service.ChatbotOperationTelemetry.Stage;
import com.lumie.ai.application.service.SemanticClaimService;
import com.lumie.ai.application.service.IdentityHintsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.json.MappingJacksonValue;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/chatbot/v2")
public class SemanticChatbotController {
    private final SemanticExecutionService execution;
    private final SemanticClaimService claims;
    private final IdentityHintsService identityHints;
    private final ChatbotOperationTelemetry timings;

    @PostMapping("/turns/{turnId}/identity-hints")
    @ResponseStatus(HttpStatus.OK)
    public IdentityHintsView identityHints(@PathVariable Long turnId,@Valid @RequestBody IdentityHints request) {
        return timings.measure(Stage.IDENTITY_HINTS, () -> identityHints.hints(turnId,request));
    }

    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode="200",content=@io.swagger.v3.oas.annotations.media.Content(schema=@io.swagger.v3.oas.annotations.media.Schema(implementation=ClaimView.class)))
    @PostMapping("/turns/{turnId}/claim")
    @ResponseStatus(HttpStatus.OK)
    public MappingJacksonValue claim(@PathVariable Long turnId,@Valid @RequestBody Claim request,
            @io.swagger.v3.oas.annotations.Parameter(description="Context representation only; absent or 2 preserves the legacy field set, 3 includes nullable choiceSlot.",schema=@io.swagger.v3.oas.annotations.media.Schema(allowableValues={"2","3"},defaultValue="2"))
            @RequestHeader(name="X-Chatbot-Context-Version",required=false) String contextVersion) {
        var view=contextView(contextVersion);
        return projected(timings.measure(Stage.CLAIM, () -> claims.claim(turnId,request)),view);
    }


    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode="200",content=@io.swagger.v3.oas.annotations.media.Content(schema=@io.swagger.v3.oas.annotations.media.Schema(implementation=ModelContext.class)))
    @PostMapping("/turns/{turnId}/selection")
    @ResponseStatus(HttpStatus.OK)
    public MappingJacksonValue selection(@PathVariable Long turnId,@Valid @RequestBody Selection request,
            @io.swagger.v3.oas.annotations.Parameter(description="Context representation only; absent or 2 preserves the legacy field set, 3 includes nullable choiceSlot.",schema=@io.swagger.v3.oas.annotations.media.Schema(allowableValues={"2","3"},defaultValue="2"))
            @RequestHeader(name="X-Chatbot-Context-Version",required=false) String contextVersion) {
        var view=contextView(contextVersion);
        return projected(timings.measure(Stage.SELECT, () -> execution.selectCandidate(turnId,request)),view);
    }

    private static Class<?> contextView(String version) {
        if (version==null || version.equals("2")) return ContextV2.class;
        if (version.equals("3")) return ContextV3.class;
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unsupported context projection version");
    }
    private static MappingJacksonValue projected(Object value,Class<?> view) {
        var result=new MappingJacksonValue(value);
        result.setSerializationView(view);
        return result;
    }

    @PostMapping("/turns/{turnId}/prepare")
    @ResponseStatus(HttpStatus.OK)
    public Prepared prepare(@PathVariable Long turnId,@Valid @RequestBody Prepare request) {
        return timings.measure(Stage.PREPARE, () -> execution.prepare(turnId,request));
    }
    @PostMapping("/turns/{turnId}/read")
    @ResponseStatus(HttpStatus.OK)
    public EvidenceView read(@PathVariable Long turnId,@Valid @RequestBody Read request) {
        return timings.measure(Stage.READ, () -> execution.read(turnId,request));
    }
    @PostMapping("/turns/{turnId}/conclude")
    @ResponseStatus(HttpStatus.OK)
    public Receipt conclude(@PathVariable Long turnId,@Valid @RequestBody Conclude request) {
        return timings.measure(Stage.CONCLUDE, () -> execution.conclude(turnId,request));
    }
    @PostMapping("/callback")
    @ResponseStatus(HttpStatus.OK)
    public Receipt complete(@Valid @RequestBody Complete request) { return timings.measure(Stage.COMPLETE, () -> execution.complete(request)); }
}
