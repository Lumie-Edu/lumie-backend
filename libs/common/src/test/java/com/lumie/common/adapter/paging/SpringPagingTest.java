package com.lumie.common.adapter.paging;

import static org.assertj.core.api.Assertions.assertThat;

import com.lumie.common.api.PageResponse;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

class SpringPagingTest {

    @Test
    void retainsOrderedSortCriteriaAndHints() {
        var sort = Sort.by(Sort.Order.desc("name").ignoreCase().nullsLast(), Sort.Order.asc("id"));
        var pageable = PageRequest.of(2, 5, sort);
        assertThat(SpringPaging.toPageable(SpringPaging.from(pageable))).isEqualTo(pageable);
        assertThat(SpringPaging.toPageable(SpringPaging.from(Pageable.unpaged(sort))).getSort()).isEqualTo(sort);
    }

    @Test
    void preservesNonStandardOffset() {
        var query = new PageQuery(2, 5, 9, List.of(new PageQuery.Order("id", PageQuery.Direction.ASC)));
        var pageable = SpringPaging.toPageable(query);
        assertThat(pageable.getOffset()).isEqualTo(9);
        assertThat(SpringPaging.from(pageable)).isEqualTo(query);
        assertThat(pageable.next().getOffset()).isEqualTo(14);
    }

    @Test
    void keepsApiEnvelopeForBoundaryPages() {
        var rows = List.of(1, 2, 3);
        List<Pageable> windows = List.of(PageRequest.of(0, 2), PageRequest.of(1, 2),
                PageRequest.of(3, 2), Pageable.unpaged());
        for (var pageable : windows) {
            int from = pageable.isUnpaged() ? 0 : (int) Math.min(pageable.getOffset(), rows.size());
            int to = pageable.isUnpaged() ? rows.size() : Math.min(from + pageable.getPageSize(), rows.size());
            var legacy = new PageImpl<>(rows.subList(from, to), pageable, rows.size());
            assertThat(PageResponse.from(PageResult.slice(rows, SpringPaging.from(pageable))))
                    .isEqualTo(PageResponse.from(legacy));
            assertThat(PageResponse.from(SpringPaging.from(legacy))).isEqualTo(PageResponse.from(legacy));
        }
        assertThat(PageResponse.from(PageResult.slice(List.of(), PageQuery.unpaged(List.of()))))
                .isEqualTo(PageResponse.from(new PageImpl<>(List.of())));
    }
}
