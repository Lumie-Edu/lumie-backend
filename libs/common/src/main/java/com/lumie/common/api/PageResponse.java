package com.lumie.common.api;

import com.lumie.common.paging.PageResult;
import org.springframework.data.domain.Page;

import java.util.List;

public record PageResponse<T>(
        List<T> items,
        int page,
        int perPage,
        long total,
        int totalPages,
        boolean hasNext
) {
    public static <T> PageResponse<T> from(PageResult<T> page) {
        return new PageResponse<>(page.items(), page.page(), page.size(), page.total(), page.totalPages(), page.hasNext());
    }

    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.hasNext()
        );
    }
}
