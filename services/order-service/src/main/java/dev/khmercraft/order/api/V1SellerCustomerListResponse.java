package dev.khmercraft.order.api;

import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.order.service.OrderLifecycleService.CustomerSummary;
import java.util.List;

public record V1SellerCustomerListResponse(
        List<V1SellerCustomerResponse> customers,
        long total,
        int page,
        int limit,
        int totalPages) {

    public V1SellerCustomerListResponse {
        customers = List.copyOf(customers);
    }

    public static V1SellerCustomerListResponse from(PageResponse<CustomerSummary> page) {
        int totalPages = page.total() == 0 ? 0 : (int) ((page.total() + page.limit() - 1) / page.limit());
        return new V1SellerCustomerListResponse(
                page.items().stream().map(V1SellerCustomerResponse::from).toList(),
                page.total(),
                page.page(),
                page.limit(),
                totalPages);
    }
}
