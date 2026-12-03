package com.lumie.classroom.adapter.in.internal;

import com.lumie.common.paging.PageResult;

import com.lumie.common.paging.PageQuery;

import com.lumie.classroom.application.service.ClassCommandService;
import com.lumie.classroom.application.service.ClassQueryService;
import com.lumie.common.tenant.TenantContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class ClassServiceAdapterTest {

    @Mock private ClassQueryService classQueryService;
    @Mock private ClassCommandService classCommandService;
    @InjectMocks private ClassServiceAdapter classServiceAdapter;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    @Test
    void teacherPagesHaveStableCanonicalIdOrdering() {
        TenantContextHolder.setTenant("target-tenant");
        TenantContextHolder.setTenantId(1L);
        given(classQueryService.getClassesByTeacher(org.mockito.ArgumentMatchers.eq(7L),org.mockito.ArgumentMatchers.any()))
                .willAnswer(invocation -> {
                    PageQuery page=invocation.getArgument(1);
                    assertThat(page.page()).isEqualTo(1);
                    assertThat(page.size()).isEqualTo(50);
                    var order=com.lumie.common.adapter.paging.SpringPaging.sort(page.orders()).getOrderFor("id");
                    assertThat(order).isNotNull();
                    assertThat(order.isAscending()).isTrue();
                    return PageResult.of(java.util.List.of(), page, 0);
                });
        classServiceAdapter.getClassesByTeacher("target-tenant",7L,1,50);
    }

    @Test
    void studentAndAllClassLookupsReturnPagedResults() {
        TenantContextHolder.setTenant("target-tenant");
        TenantContextHolder.setTenantId(1L);
        given(classQueryService.getClassesByStudent(org.mockito.ArgumentMatchers.eq(20L),
                org.mockito.ArgumentMatchers.any())).willAnswer(invocation -> {
                    PageQuery page = invocation.getArgument(1);
                    assertThat(page.page()).isZero();
                    assertThat(page.size()).isEqualTo(10);
                    return PageResult.of(List.of(), page, 0);
                });
        var students = classServiceAdapter.getClassesByStudent("target-tenant", 20L, 0, 10);
        assertThat(students.classes()).isEmpty();
        assertThat(students.totalCount()).isZero();

        given(classQueryService.listClasses(org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any())).willAnswer(invocation -> {
                    PageQuery page = invocation.getArgument(2);
                    assertThat(page.page()).isEqualTo(1);
                    assertThat(page.size()).isEqualTo(5);
                    return PageResult.of(List.of(), page, 0);
                });
        var all = classServiceAdapter.getAllClasses("target-tenant", 1, 5);
        assertThat(all.classes()).isEmpty();
        assertThat(all.totalCount()).isZero();
    }

    @Test
    void enrollmentLookups_setAndRestoreFullTenantContext() {
        TenantContextHolder.setTenant("original-tenant");
        TenantContextHolder.setTenantId(99L);
        given(classQueryService.getActiveEnrolledStudentIds()).willAnswer(invocation -> {
            assertThat(TenantContextHolder.getRequiredTenant()).isEqualTo("target-tenant");
            assertThat(TenantContextHolder.getRequiredTenantId()).isEqualTo(1L);
            return List.of(10L);
        });

        List<Long> result = classServiceAdapter.getActiveEnrolledStudentIds("target-tenant", 1L);

        assertThat(result).containsExactly(10L);
        assertThat(TenantContextHolder.getRequiredTenant()).isEqualTo("original-tenant");
        assertThat(TenantContextHolder.getRequiredTenantId()).isEqualTo(99L);

        given(classQueryService.getEnrolledStudentIds(7L)).willAnswer(invocation -> {
            assertThat(TenantContextHolder.getRequiredTenant()).isEqualTo("target-tenant");
            assertThat(TenantContextHolder.getRequiredTenantId()).isEqualTo(1L);
            return List.of(20L);
        });

        List<Long> classResult = classServiceAdapter.getEnrolledStudentIds("target-tenant", 1L, 7L);

        assertThat(classResult).containsExactly(20L);
        assertThat(TenantContextHolder.getRequiredTenant()).isEqualTo("original-tenant");
        assertThat(TenantContextHolder.getRequiredTenantId()).isEqualTo(99L);
    }
}
