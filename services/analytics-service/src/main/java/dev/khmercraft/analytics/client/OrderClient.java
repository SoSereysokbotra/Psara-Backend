package dev.khmercraft.analytics.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.security.ServiceTokens;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * order-service {@code GET /internal/orders/{id}} (§20.17, 2 s): the order as it is now, with its line ids. Read by the
 * refresh worker only, outside any transaction (A-6, Q-117).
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
    public record Line(UUID lineId, UUID productId, String productName, UUID storeId, BigDecimal unitPrice,
            int quantity, BigDecimal subtotal) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatusChange(String status, Instant at) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderSnapshot(UUID id, String orderNumber, UUID buyerId, String paymentMethod, String orderStatus,
            String channel, boolean voided, BigDecimal refundedAmount, Instant createdAt,
            List<StatusChange> statusHistory, List<Line> lines) {

        public OrderSnapshot {
            statusHistory = statusHistory == null ? List.of() : List.copyOf(statusHistory);
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    /** Empty for an order order-service does not know; any other failure is thrown, so the refresh is retried. */
    public Optional<OrderSnapshot> find(UUID orderId) {
        try {
            return Optional.ofNullable(orderRestClient.get()
                    .uri("/internal/orders/{id}", orderId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(ORDER_SERVICE))
                    .retrieve()
                    .body(OrderSnapshot.class));
        } catch (HttpClientErrorException.NotFound notFound) {
            return Optional.empty();
        }
    }
}
