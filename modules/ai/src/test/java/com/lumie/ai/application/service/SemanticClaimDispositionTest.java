package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Claim;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import java.util.List;
import com.lumie.ai.domain.entity.ChatbotTurn;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class SemanticClaimDispositionTest {
    private final ChatbotTurnService lifecycle=mock(ChatbotTurnService.class);
    private final SemanticExecutionService execution=mock(SemanticExecutionService.class);
    private final SemanticClaimService service=new SemanticClaimService(lifecycle,execution);
    private final ModelContext context=new ModelContext(2,4,Phase.IDLE,Scope.UNSPECIFIED,List.of(),List.of(),List.of(),List.of(),false,true);

    private static ChatbotTurn claimedTurn() {
        var turn = mock(ChatbotTurn.class);
        when(turn.getRequestText()).thenReturn("question");
        return turn;
    }

    @ParameterizedTest @EnumSource(TaskReadDisposition.class)
    void claimedTransportHasOneProjectionAndKeepsDispositionOutsideModelContext(TaskReadDisposition disposition) {
        var event=UUID.randomUUID();
        var turn = claimedTurn();
        when(lifecycle.claimAttempt(12L,event,1)).thenReturn(new ChatbotTurnService.AttemptClaim("claimed","token", turn));
        when(execution.claimProjection(12L,1,"token")).thenReturn(new ClaimProjection(context,disposition));
        var result=service.claim(12L,new Claim(event,1));
        assertThat(result.taskReadDisposition()).isEqualTo(disposition);
        var json=new ObjectMapper().valueToTree(result);
        assertThat(json.path("taskReadDisposition").asText()).isEqualTo(disposition.name().toLowerCase(java.util.Locale.ROOT));
        assertThat(json.path("context").has("taskReadDisposition")).isFalse();
        verify(execution,times(1)).claimProjection(12L,1,"token");
        verify(execution,never()).modelContext(anyLong(),anyInt(),anyString());
    }
    @Test void unclaimedTransportHasNoTaskDispositionOrProjection() {
        var event=UUID.randomUUID();
        when(lifecycle.claimAttempt(12L,event,1)).thenReturn(ChatbotTurnService.AttemptClaim.unclaimed("completed"));
        var result=service.claim(12L,new Claim(event,1));
        assertThat(result.taskReadDisposition()).isNull();assertThat(result.context()).isNull();
        verify(execution,never()).claimProjection(anyLong(),anyInt(),anyString());
    }
    @Test void claimedDispositionIsRequiredAndCannotAppearOnUnclaimedTurns() {
        assertThatThrownBy(() -> new ClaimView("claimed","token","message",context,null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ClaimView("denied",null,null,null,TaskReadDisposition.RESTRICTED)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void disabledActorCannotReachTheClaimOrProjection() {
        doThrow(new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED)).when(execution).authorizeClaim(12L);
        assertThatThrownBy(() -> service.claim(12L,new Claim(UUID.randomUUID(),1))).isInstanceOf(AiException.class);
        verifyNoInteractions(lifecycle);verify(execution,never()).claimProjection(anyLong(),anyInt(),anyString());
    }
}
