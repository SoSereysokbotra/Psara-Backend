package dev.khmercraft.order.api;

import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.order.service.OrderView;
import java.util.List;

public record V1OrderListResponse(
        List<V1OrderResponse> orders,
        long total,
        int page,
        int limit,
        int totalPages) {

    public V1OrderListResponse {
        orders = List.copyOf(orders);
    }

    public static V1OrderListResponse from(PageResponse<OrderView> page) {
        int totalPages = page.total() == 0 ? 0 : (int) ((page.total() + page.limit() - 1) / page.limit());
        return new V1OrderListResponse(
                page.items().stream().map(V1OrderResponse::from).toList(),
                page.total(),
                page.page(),
                page.limit(),
                totalPages);
    }
}
