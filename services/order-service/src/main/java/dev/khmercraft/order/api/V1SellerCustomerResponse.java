package dev.khmercraft.order.api;

import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.order.service.OrderLifecycleService.CustomerSummary;
import java.time.Instant;
import java.util.UUID;

public record V1SellerCustomerResponse(
        UUID buyerId,
        String buyerName,
        String buyerPhone,
        long orderCount,
        MoneyResponse totalSpent,
        Instant lastOrderAt) {

    public static V1SellerCustomerResponse from(CustomerSummary aggregate) {
        return new V1SellerCustomerResponse(
                aggregate.buyerId(),
                aggregate.buyerName(),
                aggregate.buyerPhone(),
                aggregate.orderCount(),
                MoneyResponse.usd(aggregate.totalSpent()),
                aggregate.lastOrderAt());
    }
}
