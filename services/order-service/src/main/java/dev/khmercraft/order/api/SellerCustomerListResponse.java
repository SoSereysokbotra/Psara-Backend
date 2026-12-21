package dev.khmercraft.order.api;

import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.order.service.OrderLifecycleService.CustomerSummary;
import java.util.List;

public record SellerCustomerListResponse(
        List<SellerCustomerResponse> customers,
        long total,
        int page,
        int limit,
        int totalPages) {

    public SellerCustomerListResponse {
        customers = List.copyOf(customers);
    }

    public static SellerCustomerListResponse from(PageResponse<CustomerSummary> page) {
        int totalPages = page.total() == 0 ? 0 : (int) ((page.total() + page.limit() - 1) / page.limit());
        return new SellerCustomerListResponse(
                page.items().stream().map(SellerCustomerResponse::from).toList(),
                page.total(),
                page.page(),
                page.limit(),
                totalPages);
    }
}
