package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticStaffActivationReader;
import com.lumie.ai.adapter.out.academy.SemanticStaffOnLeaveReader;
import com.lumie.ai.application.dto.request.SemanticQuery.StaffActivation;
import com.lumie.ai.application.dto.request.SemanticQuery.StaffOnLeave;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffActivationEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffActivationOutcome;
import com.lumie.auth.api.AuthService;
import com.lumie.common.exception.BusinessException;
import com.lumie.staff.api.StaffService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticStaffActivationReaderTest {
    private final AuthService accounts = mock(AuthService.class);
    private final StaffService staff = mock(StaffService.class);
    private final SemanticStaffActivationReader reader = new SemanticStaffActivationReader(accounts, staff);
    private final AccessScope owner = new AccessScope(7, 41, "OWNER", List.of(), List.of(), true);

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void staffFlagAloneDeterminesActivation(boolean active) {
        var ids = List.of(101L, 102L);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(accounts.findAccountIdsByDisplayName("한강사", 21)).thenReturn(ids);
        when(staff.findStaffActivationByAccountIds(ids)).thenReturn(List.of(active));

        var plan = new ResolvedPlan(UUID.randomUUID(), 0, new StaffActivation("한강사"), List.of(),
                "named_staff_activation", owner.stamp());
        var result = reader.read(plan, owner);
        var chain = inOrder(accounts, staff);
        chain.verify(accounts).findAccountIdsByDisplayName("한강사", 21);
        chain.verify(staff).findStaffActivationByAccountIds(ids);
        assertThat(result.values()).isEqualTo(new StaffActivationEvidence(
                active ? StaffActivationOutcome.ACTIVE : StaffActivationOutcome.INACTIVE));
        assertThat(reader.render(result)).contains(active ? "직원은 활성 상태" : "직원은 비활성 상태");
    }

    @Test
    void retiredRosterKeepsHistoricalAccessChecksButCannotReadCurrentData() {
        var history = new SemanticStaffOnLeaveReader();
        var query = new StaffOnLeave();
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(),
                "staff_employment_on_leave", owner.stamp());

        assertThat(history.authorize(plan, owner)).isTrue();
        assertThat(history.prepare(query, 0, owner, null).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> history.read(plan, owner)).isInstanceOf(BusinessException.class);
    }

    @Test
    void zeroMatchingProfilesAndMultipleProfilesDoNotInventAnActiveStatus() {
        var query = new StaffActivation("한강사");
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), "named_staff_activation", owner.stamp());
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        var noAccount = reader.read(plan, owner);
        assertThat(noAccount.values()).isEqualTo(new StaffActivationEvidence(StaffActivationOutcome.NOT_FOUND));
        assertThat(reader.render(noAccount)).contains("찾지 못했습니다");
        when(accounts.findAccountIdsByDisplayName("한강사", 21)).thenReturn(LongStream.rangeClosed(1, 21).boxed().toList());
        var overflow = reader.read(plan, owner);
        assertThat(overflow.complete()).isFalse();
        assertThat(reader.render(overflow)).contains("여러 명", "확인할 수 없습니다");
        verifyNoInteractions(staff);
        when(accounts.findAccountIdsByDisplayName("한강사", 21)).thenReturn(List.of(101L, 102L));
        when(staff.findStaffActivationByAccountIds(List.of(101L, 102L))).thenReturn(List.of(), List.of(true, false));
        assertThat(reader.read(plan, owner).values()).isEqualTo(new StaffActivationEvidence(StaffActivationOutcome.NOT_FOUND));
        assertThat(reader.read(plan, owner).values()).isEqualTo(new StaffActivationEvidence(StaffActivationOutcome.AMBIGUOUS));
    }

    @Test
    void roleChangePreventsActivationLookupAfterPreparation() {
        var state = SemanticConversationState.empty(0);
        var query = new StaffActivation("한강사");
        var instructor = new AccessScope(7, 41, "INSTRUCTOR", List.of(21L), List.of(), true);
        assertThat(reader.prepare(query, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(reader.prepare(query, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> reader.prepare(new StaffActivation(null), 0, owner, state)).isInstanceOf(BusinessException.class);
        var approved = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), "named_staff_activation", owner.stamp());
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        assertThatThrownBy(() -> reader.read(approved, owner)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(staff);
    }
}
