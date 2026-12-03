package com.lumie.billing.adapter.out.persistence;

import com.lumie.common.paging.PageQuery;
import com.lumie.billing.domain.entity.Invoice;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class InvoicePagingPersistenceAdapterTest {

    @Mock private InvoiceJpaRepository repository;
    @InjectMocks private InvoicePersistenceAdapter adapter;

    @Test
    void tenantQueriesPreserveTheRequestedPage() {
        var pageable = PageQuery.of(0, 10, List.of());
        var springPage = Page.<Invoice>empty(PageRequest.of(0, 10));
        given(repository.findByTenantId(7L, PageRequest.of(0, 10))).willReturn(springPage);
        given(repository.findByTenantSlug("tenant", PageRequest.of(0, 10))).willReturn(springPage);

        assertThat(adapter.findByTenantId(7L, pageable).items()).isEmpty();
        assertThat(adapter.findByTenantSlug("tenant", pageable).total()).isZero();
    }
}
