package com.lumie.staff.adapter.in.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.staff.application.dto.request.StaffFilterRequest;
import com.lumie.staff.application.dto.response.StaffResponse;
import com.lumie.staff.application.service.StaffQueryService;
import com.lumie.staff.domain.vo.EmploymentStatus;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class StaffServiceAdapterPagingTest {

    @Test
    void internalStaffListPreservesTenantWindowAndResponseMetadata() {
        var queryService = mock(StaffQueryService.class);
        var adapter = new StaffServiceAdapter(queryService, null, null, null);
        var window = PageQuery.of(2, 5, List.of());
        var staff = new StaffResponse(3L, 4L, "teacher", "Teacher", null, null, "INSTRUCTOR",
                null, true, EmploymentStatus.ACTIVE, null, Instant.EPOCH, Instant.EPOCH);
        given(queryService.getAllStaff(new StaffFilterRequest(true, null), window)).willAnswer(invocation -> {
            assertThat(TenantContextHolder.getTenant()).isEqualTo("academy");
            return PageResult.of(List.of(staff), window, 11);
        });

        var result = adapter.getAllStaff("academy", 2, 5);

        assertThat(result.page()).isEqualTo(2);
        assertThat(result.size()).isEqualTo(5);
        assertThat(result.totalCount()).isEqualTo(11);
        assertThat(result.staff()).singleElement().satisfies(row -> {
            assertThat(row.userId()).isEqualTo(4L);
            assertThat(row.employmentStatus()).isEqualTo("ACTIVE");
            assertThat(row.phone()).isEmpty();
            assertThat(row.email()).isEmpty();
        });
        assertThat(TenantContextHolder.getTenant()).isNull();
    }
}
