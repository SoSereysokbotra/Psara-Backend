package dev.khmercraft.order.api;

import dev.khmercraft.order.service.OrderLifecycleService.CustomerDetail;
import java.util.List;

public record V1SellerCustomerDetailResponse(
        V1SellerCustomerResponse customer,
        List<V1OrderResponse> orders) {

    public V1SellerCustomerDetailResponse {
        orders = List.copyOf(orders);
    }

    public static V1SellerCustomerDetailResponse from(CustomerDetail detail) {
        return new V1SellerCustomerDetailResponse(
                V1SellerCustomerResponse.from(detail.summary()),
                detail.orders().stream().map(V1OrderResponse::from).toList());
    }
}
