package dev.khmercraft.order.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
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

/**
 * Verifies store ownership through store-service {@code GET /internal/stores/{id}} (§20.17, A-5, A-7).
 *
 * <p>// TODO(decision): if store-service is unavailable, seller store routes fail closed with 503
 * instead of guessing ownership. Default applied: 503 UPSTREAM_UNAVAILABLE. See
 * docs/decisions/open-questions.md Q-73.
 */
@Component
public class StoreOrderClient {

    private static final Logger log = LoggerFactory.getLogger(StoreOrderClient.class);
    private static final String STORE = "store-service";

    private final RestClient restClient;
    private final ServiceTokens serviceTokens;
    private final CircuitBreakerFactory<?, ?> circuitBreakers;

    public StoreOrderClient(
            RestClient storeRestClient,
            ServiceTokens serviceTokens,
            CircuitBreakerFactory<?, ?> circuitBreakers) {
        this.restClient = storeRestClient;
        this.serviceTokens = serviceTokens;
        this.circuitBreakers = circuitBreakers;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StoreSummary(UUID id, String name, String slug, UUID ownerId) {
    }

    /** Returns normally only when {@code ownerId} owns {@code storeId}; otherwise throws 404. */
    public void assertStoreOwner(UUID storeId, UUID ownerId) {
        StoreSummary store;
        try {
            store = call(() -> restClient.get()
                    .uri("/internal/stores/{storeId}", storeId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(STORE))
                    .retrieve()
                    .body(StoreSummary.class));
        } catch (HttpClientErrorException.NotFound notFound) {
            throw new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found");
        } catch (RestClientException | CallNotPermittedException unavailable) {
            log.warn("Store service unavailable while checking store {}: {}", storeId, unavailable.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Store service is temporarily unavailable");
        }
        if (store == null || store.ownerId() == null || !store.ownerId().equals(ownerId)) {
            throw new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found");
        }
    }

    private <T> T call(Supplier<T> supplier) {
        try {
            return circuitBreakers.create("order-store").run(supplier::get);
        } catch (NoFallbackAvailableException wrapper) {
            Throwable cause = wrapper.getCause();
            if (cause instanceof CallNotPermittedException notPermitted) {
                throw notPermitted;
            }
            if (cause instanceof RestClientException restError) {
                throw restError;
            }
            if (cause instanceof TimeoutException timeout) {
                throw new RestClientException("Store call timed out", timeout);
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RestClientException("Store call failed", cause);
        }
    }
}
