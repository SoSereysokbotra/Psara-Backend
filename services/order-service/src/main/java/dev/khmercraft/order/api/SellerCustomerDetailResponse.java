package dev.khmercraft.order.api;

import dev.khmercraft.order.service.OrderLifecycleService.CustomerDetail;
import java.util.List;

public record SellerCustomerDetailResponse(
        SellerCustomerResponse customer,
        List<OrderResponse> orders) {

    public SellerCustomerDetailResponse {
        orders = List.copyOf(orders);
    }

    public static SellerCustomerDetailResponse from(CustomerDetail detail) {
        return new SellerCustomerDetailResponse(
                SellerCustomerResponse.from(detail.summary()),
                detail.orders().stream().map(OrderResponse::from).toList());
    }
}
