package dev.khmercraft.cart.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;

/** Batch reads from catalog-service; the service token is scoped to the catalog audience. */
@Component
public class CatalogClient {

    private static final Logger log = LoggerFactory.getLogger(CatalogClient.class);
    private static final String CATALOG = "catalog-service";
    private static final int MAX_BATCH = 100;

    private final RestClient restClient;
    private final ServiceTokens serviceTokens;
    private final CircuitBreakerFactory<?, ?> circuitBreakers;

    public CatalogClient(
            RestClient catalogRestClient,
            ServiceTokens serviceTokens,
            CircuitBreakerFactory<?, ?> circuitBreakers) {
        this.restClient = catalogRestClient;
        this.serviceTokens = serviceTokens;
        this.circuitBreakers = circuitBreakers;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CatalogProduct(
            UUID id, String name, String slug, BigDecimal price, String image, int stock, String status,
            UUID sellerId, String sellerName, String storeName) {

        public boolean isActive() {
            return "ACTIVE".equals(status);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ProductIds(List<UUID> ids) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Products(List<CatalogProduct> products) {
    }

    public record Enrichment(List<CatalogProduct> products, boolean available) {

        public Enrichment {
            products = List.copyOf(products);
        }
    }

    /** A catalog outage degrades reads to UNKNOWN lines; a successful empty response means deleted ids. */
    public Enrichment enrich(List<UUID> ids) {
        if (ids.isEmpty()) {
            return new Enrichment(List.of(), true);
        }
        try {
            return new Enrichment(fetch(ids), true);
        } catch (RestClientException | CallNotPermittedException | InvalidCatalogResponseException unavailable) {
            log.warn("Catalog enrichment unavailable; returning UNKNOWN cart lines ({})",
                    unavailable.getClass().getSimpleName());
            return new Enrichment(List.of(), false);
        }
    }

    public Optional<CatalogProduct> product(UUID id) {
        List<CatalogProduct> products;
        try {
            products = fetch(List.of(id));
        } catch (RestClientException | CallNotPermittedException | InvalidCatalogResponseException unavailable) {
            log.warn("Catalog product check unavailable ({})", unavailable.getClass().getSimpleName());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Product service is temporarily unavailable");
        }
        return products.stream().filter(product -> product.id().equals(id)).findFirst();
    }

    private List<CatalogProduct> fetch(List<UUID> ids) {
        List<CatalogProduct> found = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += MAX_BATCH) {
            List<UUID> batch = ids.subList(from, Math.min(ids.size(), from + MAX_BATCH));
            Products response = call(() -> restClient.post()
                    .uri("/internal/products/batch")
                    .header(ServiceTokens.HEADER, serviceTokens.mint(CATALOG))
                    .body(new ProductIds(batch))
                    .retrieve()
                    .body(Products.class));
            if (response == null || response.products() == null) {
                throw new InvalidCatalogResponseException();
            }
            for (CatalogProduct product : response.products()) {
                if (product == null || product.id() == null || product.price() == null || product.status() == null) {
                    throw new InvalidCatalogResponseException();
                }
                found.add(product);
            }
        }
        return List.copyOf(found);
    }

    private <T> T call(Supplier<T> request) {
        try {
            return circuitBreakers.create("cart-catalog").run(request::get);
        } catch (RestClientException | CallNotPermittedException failure) {
            throw failure;
        } catch (NoFallbackAvailableException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RestClientException clientFailure) {
                throw clientFailure;
            }
            if (cause instanceof CallNotPermittedException circuitOpen) {
                throw circuitOpen;
            }
            if (cause instanceof TimeoutException timeout) {
                throw new RestClientException("Catalog request timed out", timeout);
            }
            throw failure;
        } catch (NullPointerException unusableResponse) {
            throw new InvalidCatalogResponseException();
        }
    }

    private static final class InvalidCatalogResponseException extends RuntimeException {
        private InvalidCatalogResponseException() {
            super("Catalog returned an unusable response");
        }
    }
}
