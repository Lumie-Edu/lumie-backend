package com.lumie.common.paging;

import java.util.List;
import java.util.function.Function;

public record PageResult<T>(List<T> items, int page, int size, long total, int totalPages, boolean hasNext) {
    public PageResult {
        items = List.copyOf(items);
    }

    public <U> PageResult<U> map(Function<? super T, U> mapper) {
        return new PageResult<>(items.stream().map(mapper).toList(), page, size, total, totalPages, hasNext);
    }

    public static <T> PageResult<T> of(List<T> items, PageQuery query, long total) {
        int size = query.isPaged() ? query.size() : items.size();
        long effectiveTotal = !items.isEmpty() && query.isPaged() && query.offset() + size > total
                ? query.offset() + items.size() : total;
        int totalPages = size == 0 ? 1 : (int) Math.ceil((double) effectiveTotal / size);
        return new PageResult<>(items, query.page(), size, effectiveTotal, totalPages, query.page() + 1 < totalPages);
    }

    public static <T> PageResult<T> slice(List<T> items, PageQuery query) {
        if (!query.isPaged()) {
            return of(items, query, items.size());
        }
        int start = (int) Math.min(query.offset(), items.size());
        int end = (int) Math.min((long) start + query.size(), items.size());
        return of(items.subList(start, end), query, items.size());
    }
}
