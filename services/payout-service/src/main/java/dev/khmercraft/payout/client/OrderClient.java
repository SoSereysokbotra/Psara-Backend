package dev.khmercraft.payout.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.security.ServiceTokens;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Reads the settlement view of a delivered order from {@code order-service} (P9-T4). It throws on
 * any failure: the event consumer must retry and then dead-letter rather than accrue a guess.
 */
@Component
public class OrderClient {

    private static final String ORDER_SERVICE = "order-service";

    private final RestClient orderRestClient;
    private final ServiceTokens serviceTokens;

    public OrderClient(RestClient orderRestClient, ServiceTokens serviceTokens) {
        this.orderRestClient = orderRestClient;
        this.serviceTokens = serviceTokens;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderItem(
            UUID sellerId,
            UUID sellerUserId,
            String storeName,
            BigDecimal price,
            Integer quantity,
            BigDecimal subtotal) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatusChange(String status, Instant at) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SettlementOrder(
            UUID id,
            String orderNumber,
            String paymentMethod,
            String paymentStatus,
            String orderStatus,
            BigDecimal subtotal,
            BigDecimal totalAmount,
            List<OrderItem> items,
            List<StatusChange> statusHistory,
            String channel,
            boolean voided,
            String refundStatus,
            BigDecimal refundedAmount) {

        public SettlementOrder {
            items = items == null ? List.of() : List.copyOf(items);
            statusHistory = statusHistory == null ? List.of() : List.copyOf(statusHistory);
        }
    }

    public SettlementOrder getOrder(UUID orderId) {
        return Objects.requireNonNull(
                orderRestClient.get()
                        .uri("/internal/orders/{id}", orderId)
                        .header(ServiceTokens.HEADER, serviceTokens.mint(ORDER_SERVICE))
                        .retrieve()
                        .body(SettlementOrder.class),
                "empty order-service response for " + orderId);
    }
}
