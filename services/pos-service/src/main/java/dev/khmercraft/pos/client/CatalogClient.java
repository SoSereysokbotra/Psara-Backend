package dev.khmercraft.pos.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Products and stock in {@code catalog-service} (§20.17). POS sales take stock through the same reserve and
 * release calls as marketplace orders, keyed by the POS sale id (§20.10, A-8).
 */
@Component
public class CatalogClient {

    private static final Logger log = LoggerFactory.getLogger(CatalogClient.class);
    private static final String CATALOG = "catalog-service";

    private final RestClient catalogRestClient;
    private final ServiceTokens serviceTokens;
    private final ObjectMapper objectMapper;

    public CatalogClient(RestClient catalogRestClient, ServiceTokens serviceTokens, ObjectMapper objectMapper) {
        this.catalogRestClient = catalogRestClient;
        this.serviceTokens = serviceTokens;
        this.objectMapper = objectMapper;
    }

    /** {@code sellerId} is the product's store. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Product(UUID id, String name, BigDecimal price, int stock, String status, UUID sellerId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Products(List<Product> products) {
    }

    private record ProductIds(List<UUID> ids) {
    }

    public record StockLine(UUID productId, int quantity) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReservedLine(UUID productId, String name, BigDecimal price, int quantity, BigDecimal subtotal) {
    }

    private record ReserveRequest(UUID orderId, List<StockLine> lines) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ReserveResponse(List<ReservedLine> lines) {
    }

    private record ReleaseRequest(UUID orderId, List<StockLine> lines) {
    }

    /** Products of any status; unknown ids are left out. */
    public List<Product> products(Collection<UUID> ids) {
        try {
            Products found = catalogRestClient.post()
                    .uri("/internal/products/batch")
                    .header(ServiceTokens.HEADER, serviceTokens.mint(CATALOG))
                    .body(new ProductIds(List.copyOf(ids)))
                    .retrieve()
                    .body(Products.class);
            return Objects.requireNonNull(found, "empty product response").products();
        } catch (RestClientException | NullPointerException failed) {
            log.warn("catalog-service product lookup failed: {}", failed.getMessage());
            throw unavailable();
        }
    }

    /**
     * Takes stock for a POS sale, all lines or none, idempotent per {@code saleId}. {@code 409
     * INSUFFICIENT_STOCK} (with {@code available} and {@code requested}) or {@code 409 PRODUCT_UNAVAILABLE}
     * when catalog refuses.
     */
    public List<ReservedLine> reserve(UUID saleId, List<StockLine> lines) {
        try {
            ReserveResponse response = catalogRestClient.post()
                    .uri("/internal/stock/reserve")
                    .header(ServiceTokens.HEADER, serviceTokens.mint(CATALOG))
                    .body(new ReserveRequest(saleId, lines))
                    .retrieve()
                    .body(ReserveResponse.class);
            return Objects.requireNonNull(Objects.requireNonNull(response, "empty reserve response").lines(), "no lines");
        } catch (HttpClientErrorException refused) {
            throw translate(refused);
        } catch (RestClientException | NullPointerException failed) {
            log.warn("catalog-service stock reserve failed for {}: {}", saleId, failed.getMessage());
            throw unavailable();
        }
    }

    /** Gives back everything taken for {@code saleId}; idempotent. */
    public void release(UUID saleId) {
        try {
            catalogRestClient.post()
                    .uri("/internal/stock/release")
                    .header(ServiceTokens.HEADER, serviceTokens.mint(CATALOG))
                    .body(new ReleaseRequest(saleId, List.of()))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException failed) {
            log.warn("catalog-service stock release failed for {}: {}", saleId, failed.getMessage());
            throw unavailable();
        }
    }

    /** As {@link #release}, logging instead of failing: the compensation of a sale that could not be saved. */
    public void releaseQuietly(UUID saleId) {
        try {
            release(saleId);
        } catch (PlatformException failed) {
            log.error("Stock of POS sale {} was not given back; void the sale again to retry", saleId);
        }
    }

    private PlatformException translate(HttpClientErrorException refused) {
        String code = "";
        String message = "Stock reservation failed";
        Map<String, Object> details = new LinkedHashMap<>();
        try {
            JsonNode error = objectMapper.readTree(refused.getResponseBodyAsString()).path("error");
            code = error.path("code").asText("");
            message = error.path("message").asText(message);
            error.path("details").properties().forEach(entry -> details.put(entry.getKey(), value(entry.getValue())));
        } catch (IOException unreadable) {
            log.debug("catalog-service error body was not JSON");
        }
        if ("INSUFFICIENT_STOCK".equals(code)) {
            return new PlatformException(ErrorCode.INSUFFICIENT_STOCK, message, details);
        }
        if ("PRODUCT_NOT_FOUND".equals(code) || refused.getStatusCode().value() == 404) {
            return new PlatformException(ErrorCode.PRODUCT_UNAVAILABLE, "A product in this sale is no longer for sale");
        }
        log.warn("catalog-service refused a stock reserve: {} {}", refused.getStatusCode(), code);
        return unavailable();
    }

    private static Object value(JsonNode node) {
        return node.isIntegralNumber() ? node.asLong() : node.asText();
    }

    private static PlatformException unavailable() {
        return new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Catalog service is temporarily unavailable");
    }
}
