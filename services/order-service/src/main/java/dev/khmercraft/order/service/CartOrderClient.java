package dev.khmercraft.order.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Reads and clears buyer carts via cart-service internal endpoints. */
@Component
public class CartOrderClient {

    private static final Logger log = LoggerFactory.getLogger(CartOrderClient.class);
    private static final String CART = "cart-service";

    private final RestClient restClient;
    private final ServiceTokens serviceTokens;
    private final CircuitBreakerFactory<?, ?> circuitBreakers;

    public CartOrderClient(
            RestClient cartRestClient,
            ServiceTokens serviceTokens,
            CircuitBreakerFactory<?, ?> circuitBreakers) {
        this.restClient = cartRestClient;
        this.serviceTokens = serviceTokens;
        this.circuitBreakers = circuitBreakers;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CartLine(UUID productId, int quantity) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CartSnapshot(List<CartLine> items) {
    }

    public List<CartLine> getCartItems(UUID userId) {
        try {
            CartSnapshot snapshot = call(() -> restClient.get()
                    .uri("/internal/carts/{userId}", userId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(CART))
                    .retrieve()
                    .body(CartSnapshot.class));
            if (snapshot == null || snapshot.items() == null) {
                return List.of();
            }
            return snapshot.items();
        } catch (RestClientException | CallNotPermittedException unavailable) {
            log.warn("Cart service unavailable while loading cart for {}: {}", userId, unavailable.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Cart service is temporarily unavailable");
        }
    }

    public void clearCartBestEffort(UUID userId) {
        try {
            call(() -> {
                restClient.delete()
                        .uri("/internal/carts/{userId}", userId)
                        .header(ServiceTokens.HEADER, serviceTokens.mint(CART))
                        .retrieve()
                        .toBodilessEntity();
                return null;
            });
        } catch (RuntimeException exception) {
            log.warn("Best-effort cart clear failed for user {}: {}", userId, exception.getMessage());
        }
    }

    private <T> T call(Supplier<T> supplier) {
        try {
            return circuitBreakers.create("order-cart").run(supplier::get);
        } catch (NoFallbackAvailableException wrapper) {
            Throwable cause = wrapper.getCause();
            if (cause instanceof CallNotPermittedException notPermitted) {
                throw notPermitted;
            }
            if (cause instanceof RestClientException restError) {
                throw restError;
            }
            if (cause instanceof TimeoutException timeout) {
                throw new RestClientException("Cart call timed out", timeout);
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RestClientException("Cart call failed", cause);
        }
    }
}
