package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticActiveStaffReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.Count;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.staff.api.StaffService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticActiveStaffReaderTest {
    private final StaffService staff = mock(StaffService.class);
    private final SemanticActiveStaffReader reader = new SemanticActiveStaffReader(staff);
    private final SemanticQuery query = new SemanticQuery.ActiveStaffCount(true);

    @ParameterizedTest
    @ValueSource(strings = {"OWNER", "MANAGER"})
    void readsTheActiveCountForTheAuthenticatedAcademy(String role) {
        TenantContextHolder.withinContext("synthetic-a", 7L, () -> {
            var scope = new AccessScope(7, 41, role, List.of(), List.of(), true);
            when(staff.countActiveStaff("synthetic-a")).thenReturn(3L);

            var result = reader.read(plan(scope, "active_staff"), scope);

            assertThat(result.metric()).isEqualTo("staff.active_count");
            assertThat(result.values()).isEqualTo(new Count(3));
            assertThat(reader.render(result)).isEqualTo("활성 직원은 3명입니다.");
        });
    }

    @Test
    void deniesAnInstructorOrAnUnrecognizedPopulationBeforeReadingStaff() {
        var instructor = new AccessScope(7, 41, "INSTRUCTOR", List.of(), List.of(), true);
        var owner = new AccessScope(7, 42, "OWNER", List.of(), List.of(), true);

        assertThatThrownBy(() -> reader.read(plan(instructor, "active_staff"), instructor))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.read(plan(owner, "all_staff"), owner))
                .isInstanceOf(AiException.class);
        verifyNoInteractions(staff);
    }

    private ResolvedPlan plan(AccessScope scope, String population) {
        return new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), population, scope.stamp());
    }
}
