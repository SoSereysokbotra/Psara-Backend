package dev.khmercraft.payment.service;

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

/** Internal HTTP client for store-service ownership checks. */
@Component
public class StorePaymentClient {

    private static final Logger log = LoggerFactory.getLogger(StorePaymentClient.class);
    private static final String STORE = "store-service";

    private final RestClient restClient;
    private final ServiceTokens serviceTokens;
    private final CircuitBreakerFactory<?, ?> circuitBreakers;

    public StorePaymentClient(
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

    public StoreSummary getStore(UUID storeId) {
        try {
            StoreSummary summary = call(() -> restClient.get()
                    .uri("/internal/stores/{id}", storeId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(STORE))
                    .retrieve()
                    .body(StoreSummary.class));
            if (summary == null) {
                throw new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found");
            }
            return summary;
        } catch (HttpClientErrorException.NotFound notFound) {
            throw new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found");
        } catch (RestClientException | CallNotPermittedException unavailable) {
            log.warn("Store service unavailable reading {}: {}", storeId, unavailable.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Store service is temporarily unavailable");
        }
    }

    private <T> T call(Supplier<T> supplier) {
        try {
            return circuitBreakers.create("payment-store").run(supplier::get);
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
                throw new RestClientException("Store call timed out", timeout);
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RestClientException("Store call failed", cause);
        }
    }
}
