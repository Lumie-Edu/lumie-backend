package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AcademyAssistantAttemptDiscardTest {
    private AcademyAssistantTurn processing() {
        var now=Instant.now();
        var conversation=new AcademyAssistantConversation(41L,"discard",now.plusSeconds(3600));
        var turn=new AcademyAssistantTurn(conversation,41L,"discard","hash","original question",null,now.plusSeconds(45));
        turn.claim(now,now.plusSeconds(15));
        turn.replaceEvidence(new ObjectMapper().createObjectNode().put("privateValue","obsolete"));
        return turn;
    }
    @Test void automaticRetryDropsThePreviousGenerationsPayloadImmediately() {
        var turn=processing();turn.scheduleRetry(Instant.now().plusSeconds(45));
        assertThat(turn.getStatus()).isEqualTo("PENDING");assertThat(turn.getGeneration()).isEqualTo(2);
        assertThat(turn.getEvidenceJson()).isNull();assertThat(turn.getAttemptToken()).isNull();
        assertThat(turn.getRequestText()).isEqualTo("original question");
    }
    @Test void permanentFailureDropsPayloadAndPlainTokenButPreservesTheRetryInput() {
        var turn=processing();turn.failPermanently(Instant.now());
        assertThat(turn.getStatus()).isEqualTo("FAILED");assertThat(turn.getEvidenceJson()).isNull();
        assertThat(turn.getAttemptToken()).isNull();assertThat(turn.getRequestText()).isEqualTo("original question");
    }
    @org.junit.jupiter.api.Test void automaticRetryCannotGrantANewAbsoluteDeadlineButExplicitRetryCan() {
        var turn=processing();var original=turn.getDeadlineAt();
        turn.scheduleRetry(original.plusSeconds(45));
        org.assertj.core.api.Assertions.assertThat(turn.getDeadlineAt()).isEqualTo(original);
        turn.explicitRetry("new-user-request",original.plusSeconds(45));
        org.assertj.core.api.Assertions.assertThat(turn.getDeadlineAt()).isEqualTo(original.plusSeconds(45));
    }

    @Test void everyCompletionDropsTheAttemptTokenWithoutDiscardingTheStoredAnswer() {
        var turn=processing();var answer=new ObjectMapper().createObjectNode().put("text","final answer");var finished=Instant.now();
        turn.complete(answer,finished);
        assertThat(turn.getAttemptToken()).isNull();assertThat(turn.getResponseJson()).isEqualTo(answer);
        assertThat(turn.getFinishedAt()).isEqualTo(finished);assertThat(turn.getStatus()).isEqualTo("COMPLETED");
    }

    @Test void completedTokenCleanupCannotInvalidateALiveAttempt() {
        var turn=processing();var token=turn.getAttemptToken();
        org.assertj.core.api.Assertions.assertThatThrownBy(turn::discardCompletedToken).isInstanceOf(IllegalArgumentException.class);
        assertThat(turn.getAttemptToken()).isEqualTo(token);assertThat(turn.getStatus()).isEqualTo("PROCESSING");
    }

}
