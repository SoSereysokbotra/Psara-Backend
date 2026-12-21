package dev.khmercraft.payment.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Internal HTTP client for order-service. */
@Component
public class OrderPaymentClient {

    private static final Logger log = LoggerFactory.getLogger(OrderPaymentClient.class);
    private static final String ORDER = "order-service";

    private final RestClient restClient;
    private final ServiceTokens serviceTokens;
    private final CircuitBreakerFactory<?, ?> circuitBreakers;

    public OrderPaymentClient(
            RestClient orderRestClient,
            ServiceTokens serviceTokens,
            CircuitBreakerFactory<?, ?> circuitBreakers) {
        this.restClient = orderRestClient;
        this.serviceTokens = serviceTokens;
        this.circuitBreakers = circuitBreakers;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderItemSummary(String productName, int quantity, BigDecimal price) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderSummary(
            UUID id,
            String orderNumber,
            UUID buyerId,
            String buyerName,
            String buyerPhone,
            String paymentMethod,
            String paymentStatus,
            String orderStatus,
            BigDecimal totalAmount,
            List<OrderItemSummary> items) {
    }

    public OrderSummary getOrder(UUID orderId) {
        try {
            OrderSummary summary = call(() -> restClient.get()
                    .uri("/internal/orders/{id}", orderId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(ORDER))
                    .retrieve()
                    .body(OrderSummary.class));
            if (summary == null) {
                throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found");
            }
            return summary;
        } catch (HttpClientErrorException.NotFound notFound) {
            throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found");
        } catch (RestClientException | CallNotPermittedException unavailable) {
            log.warn("Order service unavailable reading {}: {}", orderId, unavailable.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Order service is temporarily unavailable");
        }
    }

    public void markPaidBestEffort(UUID orderId, String tranId) {
        try {
            call(() -> {
                restClient.post()
                        .uri("/internal/orders/{id}/mark-paid", orderId)
                        .header(ServiceTokens.HEADER, serviceTokens.mint(ORDER))
                        .body(Map.of("paymentTranId", tranId))
                        .retrieve()
                        .toBodilessEntity();
                return null;
            });
        } catch (RuntimeException exception) {
            log.warn("Best-effort mark-paid failed for order {}; payment.succeeded.v1 will reconcile",
                    orderId, exception);
        }
    }

    private <T> T call(Supplier<T> supplier) {
        try {
            return circuitBreakers.create("payment-order").run(supplier::get);
        } catch (NoFallbackAvailableException wrapper) {
            Throwable cause = wrapper.getCause();
            if (cause instanceof HttpClientErrorException httpError) {
                throw httpError;
            }
            if (cause instanceof CallNotPermittedException notPermitted) {
                throw notPermitted;
            }
            if (cause instanceof RestClientException restError) {
                throw restError;
            }
            if (cause instanceof TimeoutException timeout) {
                throw new RestClientException("Order call timed out", timeout);
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RestClientException("Order call failed", cause);
        }
    }
}
