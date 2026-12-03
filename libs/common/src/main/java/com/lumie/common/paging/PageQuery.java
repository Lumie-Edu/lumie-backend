package com.lumie.common.paging;

import java.util.List;
import java.util.Objects;

/** Paging and ordering requested by an application use case. A size of zero represents no limit. */
public record PageQuery(int page, int size, long offset, List<Order> orders) {
    public PageQuery {
        if (page < 0 || size < 0 || offset < 0 || (size == 0 && (page != 0 || offset != 0))) {
            throw new IllegalArgumentException("Invalid page window");
        }
        orders = List.copyOf(orders);
    }

    public static PageQuery of(int page, int size, List<Order> orders) {
        if (size < 1) {
            throw new IllegalArgumentException("Page size must be positive");
        }
        return new PageQuery(page, size, (long) page * size, orders);
    }

    public static PageQuery unpaged(List<Order> orders) {
        return new PageQuery(0, 0, 0, orders);
    }

    public boolean isPaged() {
        return size > 0;
    }

    public PageQuery next() {
        return isPaged() ? new PageQuery(page + 1, size, offset + size, orders) : this;
    }

    public enum Direction { ASC, DESC }
    public enum NullOrder { NATIVE, NULLS_FIRST, NULLS_LAST }

    public record Order(String property, Direction direction, boolean ignoreCase, NullOrder nullOrder) {
        public Order {
            Objects.requireNonNull(direction);
            Objects.requireNonNull(nullOrder);
            if (property == null || property.isBlank()) {
                throw new IllegalArgumentException("Sort property must be present");
            }
        }

        public Order(String property, Direction direction) {
            this(property, direction, false, NullOrder.NATIVE);
        }
    }
}
