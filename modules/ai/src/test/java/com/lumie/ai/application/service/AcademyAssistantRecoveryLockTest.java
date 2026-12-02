package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.port.out.AcademyAssistantOutboxPersistencePort;
import com.lumie.ai.application.port.out.AcademyAssistantTurnMaintenancePort;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import com.lumie.ai.domain.entity.AcademyAssistantOutbox;
import com.lumie.ai.domain.entity.AcademyAssistantTurn;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class AcademyAssistantRecoveryLockTest {
    private final AcademyAssistantOutboxPersistencePort outbox=mock(AcademyAssistantOutboxPersistencePort.class);
    private final AcademyAssistantTurnMaintenancePort maintenance=mock(AcademyAssistantTurnMaintenancePort.class);
    private final ObjectMapper mapper=new ObjectMapper();
    private final Instant now=Instant.now();

    @AfterEach void clear() { TenantContextHolder.clear(); }
    private AcademyAssistantTurn candidate() {
        TenantContextHolder.setTenant("synthetic-a");TenantContextHolder.setTenantId(7L);
        var conversation=new AcademyAssistantConversation(41L,"recovery",now.plusSeconds(3600));
        ReflectionTestUtils.setField(conversation,"id",3L);
        var turn=new AcademyAssistantTurn(conversation,41L,"recovery","hash","private-question",null,now.plusSeconds(45));
        ReflectionTestUtils.setField(turn,"id",12L);
        turn.claim(now.minusSeconds(30),now.minusSeconds(5));
        when(maintenance.expiredAttempts(now,100)).thenReturn(List.of(new AcademyAssistantTurnMaintenancePort.ExpiredTurn(12L,3L,41L)));
        when(maintenance.lockConversation(3L,41L)).thenReturn(Optional.of(conversation));
        when(maintenance.lockTurn(12L)).thenReturn(Optional.of(turn));
        return turn;
    }
    @Test void aTurnCompletedAfterDiscoveryIsNotOverwrittenByRecovery() {
        var turn=candidate();
        var answer=mapper.createObjectNode().put("text","final");
        var proof=mapper.createObjectNode().put("completionId","final-proof");
        turn.completeWithAuthorization(answer,proof,now.minusSeconds(1));
        var service=new AcademyAssistantOutboxService(outbox,maintenance,mapper);
        assertThat(service.recoverExpiredLeases(now)).isZero();
        assertThat(turn.getStatus()).isEqualTo("COMPLETED");assertThat(turn.getEvidenceJson()).isEqualTo(proof);
        var order=inOrder(maintenance);
        order.verify(maintenance).lockConversation(3L,41L);order.verify(maintenance).lockTurn(12L);
        verify(outbox,never()).save(any());
    }
    @Test void aFreshLeaseInANewerGenerationIsNotRecoveredFromAnOldCandidate() {
        var turn=candidate();turn.scheduleRetry(now.plusSeconds(45));turn.claim(now,now.plusSeconds(15));
        var token=turn.getAttemptToken();
        var service=new AcademyAssistantOutboxService(outbox,maintenance,mapper);
        assertThat(service.recoverExpiredLeases(now)).isZero();
        assertThat(turn.getStatus()).isEqualTo("PROCESSING");assertThat(turn.getGeneration()).isEqualTo(2);
        assertThat(turn.getAttemptToken()).isEqualTo(token);verify(outbox,never()).save(any());
    }
    @Test void aStillExpiredLockedAttemptCreatesOneFencedRetryEventWithoutQuestionText() {
        var turn=candidate();
        var service=new AcademyAssistantOutboxService(outbox,maintenance,mapper);
        assertThat(service.recoverExpiredLeases(now)).isEqualTo(1);
        assertThat(turn.getStatus()).isEqualTo("PENDING");assertThat(turn.getGeneration()).isEqualTo(2);
        var event=ArgumentCaptor.forClass(AcademyAssistantOutbox.class);verify(outbox).save(event.capture());
        assertThat(event.getValue().getGeneration()).isEqualTo(2);
        assertThat(event.getValue().getPayload().toString()).doesNotContain("private-question");
    }
    @Test void automaticRecoveryCannotExtendTheExistingAbsoluteTurnDeadline() {
        var turn=candidate();var deadline=now.plusSeconds(5);ReflectionTestUtils.setField(turn,"deadlineAt",deadline);
        var service=new AcademyAssistantOutboxService(outbox,maintenance,mapper);
        assertThat(service.recoverExpiredLeases(now)).isEqualTo(1);
        assertThat(turn.getDeadlineAt()).isBeforeOrEqualTo(deadline);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"missing_conversation","missing_turn","conversation_id","conversation_owner","turn_id","turn_owner","parent_id","parent_owner","fresh_pending","failed","null_lease"})
    void changedLockedIdentityOrNonExpiredStatusCannotMutateTheDiscoveredCandidate(String change) {
        var turn=candidate();var parent=turn.getConversation();
        if (change.equals("missing_conversation")) when(maintenance.lockConversation(3L,41L)).thenReturn(Optional.empty());
        if (change.equals("missing_turn")) when(maintenance.lockTurn(12L)).thenReturn(Optional.empty());
        if (change.equals("conversation_id")) ReflectionTestUtils.setField(parent,"id",4L);
        if (change.equals("conversation_owner")) ReflectionTestUtils.setField(parent,"ownerId",42L);
        if (change.equals("turn_id")) ReflectionTestUtils.setField(turn,"id",13L);
        if (change.equals("turn_owner")) ReflectionTestUtils.setField(turn,"ownerId",42L);
        if (change.equals("parent_id") || change.equals("parent_owner")) {
            var other=new AcademyAssistantConversation(change.equals("parent_owner")?42L:41L,"foreign",now.plusSeconds(3600));
            ReflectionTestUtils.setField(other,"id",change.equals("parent_id")?4L:3L);ReflectionTestUtils.setField(turn,"conversation",other);
        }
        if (change.equals("fresh_pending")) turn.scheduleRetry(now.plusSeconds(45));
        if (change.equals("failed")) turn.failPermanently(now);
        if (change.equals("null_lease")) ReflectionTestUtils.setField(turn,"leaseUntil",null);
        var status=turn.getStatus();var generation=turn.getGeneration();var token=turn.getAttemptToken();var deadline=turn.getDeadlineAt();
        var service=new AcademyAssistantOutboxService(outbox,maintenance,mapper);
        assertThat(service.recoverExpiredLeases(now)).isZero();
        assertThat(turn.getStatus()).isEqualTo(status);assertThat(turn.getGeneration()).isEqualTo(generation);
        assertThat(turn.getAttemptToken()).isEqualTo(token);assertThat(turn.getDeadlineAt()).isEqualTo(deadline);
        verify(outbox,never()).save(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"pending_deadline","processing_deadline","generation_cap"})
    void expiredBudgetOrExhaustedAutomaticAttemptsFailWithoutAnotherOutboxEvent(String state) {
        var turn=candidate();
        if (state.equals("pending_deadline")) turn.scheduleRetry(now);
        if (state.equals("processing_deadline")) ReflectionTestUtils.setField(turn,"deadlineAt",now);
        if (state.equals("generation_cap")) ReflectionTestUtils.setField(turn,"generation",2);
        var generation=turn.getGeneration();var deadline=turn.getDeadlineAt();
        assertThat(new AcademyAssistantOutboxService(outbox,maintenance,mapper).recoverExpiredLeases(now)).isEqualTo(1);
        assertThat(turn.getStatus()).isEqualTo("FAILED");assertThat(turn.getGeneration()).isEqualTo(generation);
        assertThat(turn.getDeadlineAt()).isEqualTo(deadline);assertThat(turn.getFinishedAt()).isEqualTo(now);
        assertThat(turn.getAttemptToken()).isNull();assertThat(turn.getEvidenceJson()).isNull();verify(outbox,never()).save(any());
    }

}
