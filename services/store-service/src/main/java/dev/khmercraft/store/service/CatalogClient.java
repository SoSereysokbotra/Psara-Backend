package dev.khmercraft.store.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** The internal API of catalog-service (§20.17): the product data that storefront pages show. */
@Component
public class CatalogClient {

    private static final Logger log = LoggerFactory.getLogger(CatalogClient.class);
    private static final String CATALOG = "catalog-service";
    private static final int MAX_BATCH = 100;

    private final RestClient catalogRestClient;
    private final ServiceTokens serviceTokens;

    public CatalogClient(RestClient catalogRestClient, ServiceTokens serviceTokens) {
        this.catalogRestClient = catalogRestClient;
        this.serviceTokens = serviceTokens;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CatalogProduct(
            UUID id, String name, BigDecimal price, String image, String status, UUID sellerId, String category,
            String description) {

        public boolean isPublished() {
            return "ACTIVE".equals(status);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CatalogSeller(
            UUID sellerUserId, String slug, String sellerName, String storeName, String location, long productCount,
            BigDecimal rating, long reviewCount, long soldCount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Products(List<CatalogProduct> products) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Sellers(List<CatalogSeller> sellers) {
    }

    /** The products that exist, in any order and with any status. */
    public List<CatalogProduct> products(List<UUID> ids) {
        List<CatalogProduct> found = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += MAX_BATCH) {
            List<UUID> batch = ids.subList(from, Math.min(ids.size(), from + MAX_BATCH));
            found.addAll(call(() -> catalogRestClient.post().uri("/internal/products/batch")
                    .header(ServiceTokens.HEADER, serviceTokens.mint(CATALOG))
                    .body(Map.of("ids", batch))
                    .retrieve().body(Products.class)).products());
        }
        return found;
    }

    /** Sellers with a published product, best selling first. */
    public List<CatalogSeller> sellers() {
        return call(() -> catalogRestClient.get().uri("/internal/sellers")
                .header(ServiceTokens.HEADER, serviceTokens.mint(CATALOG))
                .retrieve().body(Sellers.class)).sellers();
    }

    private static <T> T call(Supplier<T> request) {
        try {
            return Objects.requireNonNull(request.get(), "empty answer");
        } catch (RestClientException | NullPointerException failed) {
            log.warn("catalog-service gave no usable answer: {}", failed.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Service is temporarily unavailable");
        }
    }
}
