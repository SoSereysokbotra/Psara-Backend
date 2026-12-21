package dev.khmercraft.order.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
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

/** Reserves and releases stock on catalog-service with circuit breaker and timeout protection. */
@Component
public class CatalogOrderClient {

    private static final Logger log = LoggerFactory.getLogger(CatalogOrderClient.class);
    private static final String CATALOG = "catalog-service";

    private final RestClient restClient;
    private final ServiceTokens serviceTokens;
    private final CircuitBreakerFactory<?, ?> circuitBreakers;
    private final ObjectMapper objectMapper;

    public CatalogOrderClient(
            RestClient catalogRestClient,
            ServiceTokens serviceTokens,
            CircuitBreakerFactory<?, ?> circuitBreakers,
            ObjectMapper objectMapper) {
        this.restClient = catalogRestClient;
        this.serviceTokens = serviceTokens;
        this.circuitBreakers = circuitBreakers;
        this.objectMapper = objectMapper;
    }

    public record ReserveLineRequest(UUID productId, int quantity) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReservedLine(
            UUID productId,
            String name,
            BigDecimal price,
            int quantity,
            BigDecimal subtotal,
            UUID sellerId,
            UUID sellerUserId,
            String sellerName,
            String storeName,
            String image) {
    }

    private record ReserveRequest(UUID orderId, List<ReserveLineRequest> lines) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ReserveResponse(List<ReservedLine> lines) {
    }

    private record ReleaseRequest(UUID orderId, List<ReserveLineRequest> lines) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ReleaseResponse(boolean released) {
    }

    private record ReserveOutcome(List<ReservedLine> lines, PlatformException clientError) {
    }

    public List<ReservedLine> reserveStock(UUID orderId, List<ReserveLineRequest> lines) {
        ReserveOutcome outcome;
        try {
            outcome = call(() -> {
                try {
                    ReserveResponse response = restClient.post()
                            .uri("/internal/stock/reserve")
                            .header(ServiceTokens.HEADER, serviceTokens.mint(CATALOG))
                            .body(new ReserveRequest(orderId, lines))
                            .retrieve()
                            .body(ReserveResponse.class);
                    if (response == null || response.lines() == null) {
                        throw new InvalidUpstreamResponseException("Empty stock reserve response");
                    }
                    return new ReserveOutcome(response.lines(), null);
                } catch (HttpClientErrorException clientError) {
                    return new ReserveOutcome(null, translateClientError(clientError));
                }
            });
        } catch (RestClientException | CallNotPermittedException | InvalidUpstreamResponseException unavailable) {
            log.warn("Catalog stock reserve unavailable for order {}: {}", orderId, unavailable.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Catalog service is temporarily unavailable");
        }
        if (outcome.clientError() != null) {
            throw outcome.clientError();
        }
        return outcome.lines();
    }

    public boolean releaseStockBestEffort(UUID orderId) {
        try {
            ReleaseResponse response = call(() -> restClient.post()
                    .uri("/internal/stock/release")
                    .header(ServiceTokens.HEADER, serviceTokens.mint(CATALOG))
                    .body(new ReleaseRequest(orderId, List.of()))
                    .retrieve()
                    .body(ReleaseResponse.class));
            return response != null && response.released();
        } catch (RuntimeException exception) {
            log.error("Failed to release stock for order {}; recovery job will reconcile", orderId, exception);
            return false;
        }
    }

    private PlatformException translateClientError(HttpClientErrorException exception) {
        try {
            JsonNode root = objectMapper.readTree(exception.getResponseBodyAsString());
            JsonNode error = root.path("error");
            String code = error.path("code").asText("");
            String message = error.path("message").asText("Stock reservation failed");
            Map<String, Object> details = new LinkedHashMap<>();
            JsonNode detailsNode = error.path("details");
            if (detailsNode.isObject()) {
                detailsNode.fields().forEachRemaining(entry -> details.put(entry.getKey(), jsonValue(entry.getValue())));
            }
            if ("INSUFFICIENT_STOCK".equals(code)) {
                return new PlatformException(ErrorCode.INSUFFICIENT_STOCK, message, details);
            }
            if ("PRODUCT_NOT_FOUND".equals(code)) {
                return new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, message, details);
            }
            if ("VALIDATION_ERROR".equals(code)) {
                return new PlatformException(ErrorCode.VALIDATION_ERROR, message, details);
            }
        } catch (Exception ignored) {
            // Fall through to generic handling.
        }
        if (exception.getStatusCode().value() == 409) {
            return new PlatformException(ErrorCode.INSUFFICIENT_STOCK, "Insufficient stock");
        }
        if (exception.getStatusCode().value() == 404) {
            return new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, "Product not found");
        }
        return new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Catalog service rejected stock request");
    }

    private static Object jsonValue(JsonNode node) {
        if (node.isInt() || node.isLong()) {
            return node.asLong();
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        return node.asText();
    }

    private <T> T call(Supplier<T> supplier) {
        try {
            return circuitBreakers.create("order-catalog").run(supplier::get);
        } catch (NoFallbackAvailableException wrapper) {
            Throwable cause = wrapper.getCause();
            if (cause instanceof CallNotPermittedException notPermitted) {
                throw notPermitted;
            }
            if (cause instanceof RestClientException restError) {
                throw restError;
            }
            if (cause instanceof TimeoutException timeout) {
                throw new RestClientException("Catalog call timed out", timeout);
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RestClientException("Catalog call failed", cause);
        }
    }

    private static final class InvalidUpstreamResponseException extends RuntimeException {
        InvalidUpstreamResponseException(String message) {
            super(message);
        }
    }
}
