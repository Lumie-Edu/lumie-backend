package com.lumie.common.adapter.paging;

import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

public final class SpringPaging {

    private SpringPaging() {
    }

    public static PageQuery from(Pageable pageable) {
        List<PageQuery.Order> orders = orders(pageable.getSort());
        return pageable.isUnpaged() ? PageQuery.unpaged(orders)
                : new PageQuery(pageable.getPageNumber(), pageable.getPageSize(), pageable.getOffset(), orders);
    }

    public static List<PageQuery.Order> orders(Sort sort) {
        if (sort == null) {
            return List.of();
        }
        return sort.stream().map(order -> new PageQuery.Order(
                order.getProperty(), PageQuery.Direction.valueOf(order.getDirection().name()),
                order.isIgnoreCase(), PageQuery.NullOrder.valueOf(order.getNullHandling().name()))).toList();
    }

    public static Sort sort(List<PageQuery.Order> orders) {
        return Sort.by(orders.stream().map(order -> {
            var converted = new Sort.Order(Sort.Direction.valueOf(order.direction().name()),
                    order.property(), Sort.NullHandling.valueOf(order.nullOrder().name()));
            return order.ignoreCase() ? converted.ignoreCase() : converted;
        }).toList());
    }

    public static Pageable toPageable(PageQuery query) {
        Sort sort = sort(query.orders());
        if (!query.isPaged()) {
            return Pageable.unpaged(sort);
        }
        if (query.offset() == (long) query.page() * query.size()) {
            return PageRequest.of(query.page(), query.size(), sort);
        }
        return new OffsetPageable(query, sort);
    }

    public static <T> PageResult<T> from(Page<T> page) {
        return new PageResult<>(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages(), page.hasNext());
    }

    private record OffsetPageable(PageQuery query, Sort sort) implements Pageable {
        @Override public int getPageNumber() { return query.page(); }
        @Override public int getPageSize() { return query.size(); }
        @Override public long getOffset() { return query.offset(); }
        @Override public Sort getSort() { return sort; }
        @Override public Pageable next() { return new OffsetPageable(query.next(), sort); }
        @Override public boolean hasPrevious() { return query.page() > 0; }
        @Override public Pageable previousOrFirst() {
            return hasPrevious() ? new OffsetPageable(new PageQuery(
                    query.page() - 1, query.size(), Math.max(0, query.offset() - query.size()), query.orders()), sort)
                    : first();
        }
        @Override public Pageable first() { return withPage(0); }
        @Override public Pageable withPage(int page) { return PageRequest.of(page, query.size(), sort); }
    }
}
