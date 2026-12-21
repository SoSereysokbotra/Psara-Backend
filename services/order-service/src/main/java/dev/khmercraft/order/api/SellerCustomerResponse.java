package dev.khmercraft.order.api;

import dev.khmercraft.order.service.OrderLifecycleService.CustomerSummary;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record SellerCustomerResponse(
        UUID buyerId,
        String buyerName,
        String buyerPhone,
        long orderCount,
        BigDecimal totalSpent,
        Instant lastOrderAt) {

    public static SellerCustomerResponse from(CustomerSummary aggregate) {
        return new SellerCustomerResponse(
                aggregate.buyerId(),
                aggregate.buyerName(),
                aggregate.buyerPhone(),
                aggregate.orderCount(),
                aggregate.totalSpent(),
                aggregate.lastOrderAt());
    }
}
