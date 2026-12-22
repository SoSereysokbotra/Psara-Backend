package dev.khmercraft.review.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Fail-closed order lookup against {@code order-service} for review eligibility (BR-34). */
@Component
public class OrderClient {

    private static final Logger log = LoggerFactory.getLogger(OrderClient.class);
    private static final String ORDER_SERVICE = "order-service";

    private final RestClient orderRestClient;
    private final ServiceTokens serviceTokens;

    public OrderClient(RestClient orderRestClient, ServiceTokens serviceTokens) {
        this.orderRestClient = orderRestClient;
        this.serviceTokens = serviceTokens;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderItemSnapshot(UUID productId, String productName, UUID sellerId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderSnapshot(
            UUID id,
            UUID buyerId,
            String buyerName,
            String orderStatus,
            List<OrderItemSnapshot> items) {
    }

    public OrderSnapshot getOrder(UUID orderId) {
        try {
            return Objects.requireNonNull(
                    orderRestClient.get()
                            .uri("/internal/orders/{id}", orderId)
                            .header(ServiceTokens.HEADER, serviceTokens.mint(ORDER_SERVICE))
                            .retrieve()
                            .body(OrderSnapshot.class),
                    "empty order response");
        } catch (HttpClientErrorException.NotFound notFound) {
            throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found");
        } catch (RestClientException | NullPointerException failed) {
            log.warn("order-service lookup failed for {}: {}", orderId, failed.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Order service is temporarily unavailable");
        }
    }
}
