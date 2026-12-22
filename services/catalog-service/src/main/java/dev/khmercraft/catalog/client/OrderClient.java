package dev.khmercraft.catalog.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Fail-closed open-order check against {@code order-service} before archiving a product (BR-57).
 */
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
    record OpenOrdersResponse(boolean open, long count) {
    }

    public boolean hasOpenOrders(UUID productId) {
        try {
            OpenOrdersResponse response = Objects.requireNonNull(
                    orderRestClient.get()
                            .uri("/internal/orders/open-for-product/{productId}", productId)
                            .header(ServiceTokens.HEADER, serviceTokens.mint(ORDER_SERVICE))
                            .retrieve()
                            .body(OpenOrdersResponse.class),
                    "empty open-orders response");
            return response.open() || response.count() > 0;
        } catch (RestClientException | NullPointerException failed) {
            log.warn("order-service open-order check failed for {}: {}", productId, failed.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE,
                    "Unable to verify open orders; archive aborted");
        }
    }
}
