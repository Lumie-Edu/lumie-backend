package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SemanticTurnLeaseBoundaryTest {
    private final Instant now=Instant.parse("2026-11-27T00:00:00Z");
    private AcademyAssistantTurn turn() {
        return new AcademyAssistantTurn(new AcademyAssistantConversation(41L,"lease-fixture",now.plusSeconds(3600)),
                41L,"request","fingerprint","question",null,now.plusSeconds(45));
    }

    @ParameterizedTest @ValueSource(strings={"completed","failed"})
    void terminalTurnsCannotBeClaimedByRedelivery(String terminal) {
        var turn=turn();turn.claim(now,now.plusSeconds(15));
        if (terminal.equals("completed")) turn.complete(new ObjectMapper().createObjectNode().put("text","stored"),now);
        else turn.failPermanently(now);
        var response=turn.getResponseJson();var status=turn.getStatus();var generation=turn.getGeneration();
        assertThat(turn.claim(now.plusSeconds(1),now.plusSeconds(16))).isNull();
        assertThat(turn.getStatus()).isEqualTo(status);assertThat(turn.getGeneration()).isEqualTo(generation);
        assertThat(turn.getResponseJson()).isEqualTo(response);assertThat(turn.getFinishedAt()).isEqualTo(now);
        assertThat(turn.getAttemptToken()).isNull();assertThat(turn.getLeaseUntil()).isNull();
    }

    @Test void redeliveryCannotReplaceAnUnexpiredLeaseOrItsToken() {
        var turn=turn();var lease=now.plusSeconds(15);var first=turn.claim(now,lease);
        assertThat(turn.claim(now.plusSeconds(1),now.plusSeconds(30))).isNull();
        assertThat(turn.getAttemptToken()).isEqualTo(first);assertThat(turn.getLeaseUntil()).isEqualTo(lease);
        assertThat(turn.ownsAttempt(1,first,now.plusSeconds(1))).isTrue();
    }

    @ParameterizedTest @ValueSource(strings={"missing","expired","equal"})
    void aNonliveLeaseCanBeReclaimedButItsPreviousTokenCannotBeUsed(String leaseState) {
        var turn=turn();var oldLease=leaseState.equals("missing")?null:leaseState.equals("expired")?now.minusSeconds(1):now;
        var first=turn.claim(now.minusSeconds(2),oldLease);var next=turn.claim(now,now.plusSeconds(15));
        assertThat(next).isNotBlank().isNotEqualTo(first);assertThat(turn.getGeneration()).isEqualTo(1);
        assertThat(turn.ownsAttempt(1,first,now)).isFalse();assertThat(turn.ownsAttempt(1,next,now)).isTrue();
    }

    @Test void missingLeaseNeverConveysAttemptOwnership() {
        var turn=turn();var token=turn.claim(now,null);
        assertThat(turn.ownsAttempt(1,token,now)).isFalse();
    }

    @Test void discardingAnAttemptTokenRevokesOwnershipEvenWhileTheLeaseIsLive() {
        var turn=turn();var token=turn.claim(now,now.plusSeconds(15));turn.discardAttemptPayload();
        assertThat(turn.getStatus()).isEqualTo("PROCESSING");assertThat(turn.ownsAttempt(1,token,now)).isFalse();
    }
}
