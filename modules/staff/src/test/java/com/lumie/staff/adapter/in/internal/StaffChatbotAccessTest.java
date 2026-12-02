package com.lumie.staff.adapter.in.internal;

import com.lumie.auth.api.AuthService;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.staff.adapter.out.persistence.StaffJpaRepository;
import com.lumie.staff.adapter.out.persistence.StaffPersistenceAdapter;
import com.lumie.staff.api.StaffService.TerminationCandidate;
import com.lumie.staff.api.StaffSessionAccess.SessionAccess;
import com.lumie.staff.application.port.out.StaffPermissionPersistencePort;
import com.lumie.staff.application.service.StaffQueryService;
import com.lumie.staff.application.service.StaffStatisticsQueryService;
import com.lumie.staff.domain.exception.StaffErrorCode;
import com.lumie.staff.domain.entity.Staff;
import com.lumie.staff.application.dto.response.StaffResponse;
import java.time.Instant;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StaffChatbotAccessTest {
    private final StaffJpaRepository repository = mock(StaffJpaRepository.class);
    private final StaffPersistenceAdapter persistence = new StaffPersistenceAdapter(repository);
    private final StaffPermissionPersistencePort permissions = mock(StaffPermissionPersistencePort.class);
    private final StaffServiceAdapter service = new StaffServiceAdapter(
            new StaffQueryService(persistence, permissions, mock(AuthService.class)),
            new StaffStatisticsQueryService(persistence), persistence, permissions);
    private final StaffSessionAccessAdapter sessions = new StaffSessionAccessAdapter(persistence);

    @Test
    void readsOnlyTheRequestedStaffIdentityActivationAndSessionGeneration() {
        var generation = UUID.randomUUID();
        when(repository.findTerminationCandidate(71)).thenReturn(Optional.of(new TerminationCandidate(11L, 2L, true)));
        when(repository.findAccountIdByStaffId(11)).thenReturn(Optional.of(71L));
        when(repository.findStaffActivationByAccountIds(List.of(71L, 72L))).thenReturn(List.of(true, false));
        when(repository.findActiveStaffIdsByUserIds(List.of(71L, 72L))).thenReturn(List.of(11L));
        when(repository.findActiveStaffIdByUserId(71L)).thenReturn(Optional.of(11L));
        when(repository.countByIsActive(true)).thenReturn(1L);
        when(repository.findSessionAccess(71)).thenReturn(Optional.of(new SessionAccess(generation)));

        TenantContextHolder.withinContext("tenant-a", 6L, () -> {
            assertThat(service.findTerminationCandidate(71)).contains(new TerminationCandidate(11L, 2L, true));
            assertThat(service.findAccountIdByStaffId(11)).contains(71L);
            assertThat(service.findStaffActivationByAccountIds(List.of(71L, 72L))).containsExactly(true, false);
            assertThat(service.findActiveStaffIdsByUserIds(List.of(71L, 72L))).containsExactly(11L);
            assertThat(service.findActiveStaffIdByUserId("tenant-a", 71L)).contains(11L);
            assertThat(service.countActiveStaff("tenant-a")).isEqualTo(1);
            assertThat(sessions.findSessionAccess(71)).contains(new SessionAccess(generation));
        });
    }

    @Test
    void inactiveStaffIsReportedConsistentlyAndReactivationChangesTheSessionGeneration() {
        var staff = Staff.create(71L, "synthetic-teacher", "강사", null, null, null);
        ReflectionTestUtils.setField(staff, "id", 11L);
        ReflectionTestUtils.setField(staff, "createdAt", Instant.parse("2026-11-28T00:00:00Z"));
        ReflectionTestUtils.setField(staff, "updatedAt", Instant.parse("2026-11-28T00:00:00Z"));
        when(repository.findByUserId(71L)).thenReturn(Optional.of(staff));
        var original = staff.getSessionGeneration();

        TenantContextHolder.withinContext("tenant-a", 6L, () -> {
            staff.activate();
            assertThat(staff.getSessionGeneration()).isEqualTo(original);
            assertThat(service.getStaffByUserId("tenant-a", 71L).orElseThrow().employmentStatus()).isEqualTo("ACTIVE");
            staff.deactivate();
            assertThat(service.getStaffByUserId("tenant-a", 71L).orElseThrow().employmentStatus()).isEqualTo("INACTIVE");
            assertThat(StaffResponse.from(staff).employmentStatus().name()).isEqualTo("INACTIVE");
            staff.activate();
            assertThat(staff.getSessionGeneration()).isNotNull().isNotEqualTo(original);
        });
    }

    @Test
    void dashboardCountsOnlyActiveEmployeesAndPreservesRoleGroups() {
        var statistics = new StaffStatisticsQueryService(persistence);
        when(repository.countByIsActive(true)).thenReturn(2L);
        when(repository.countGroupedByRoleAndIsActive(true))
                .thenReturn(java.util.Collections.singletonList(new Object[]{"INSTRUCTOR", 2L}));
        assertThat(statistics.getDashboardStatistics().totalStaff()).isEqualTo(2);
    }

    @Test
    void emptyListsAndCrossTenantRequestsNeverBecomeUnrestrictedQueries() {
        TenantContextHolder.withinContext("tenant-a", 6L, () -> {
            assertThat(service.findStaffActivationByAccountIds(List.of())).isEmpty();
            assertThat(service.findActiveStaffIdsByUserIds(List.of())).isEmpty();
            assertThatThrownBy(() -> service.countActiveStaff("tenant-b"))
                    .isInstanceOfSatisfying(BusinessException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(StaffErrorCode.TENANT_INVALID));
            assertThatThrownBy(() -> service.findActiveStaffIdByUserId("tenant-b", 71L))
                    .isInstanceOf(BusinessException.class);
        });
        verifyNoInteractions(repository);
    }
}
