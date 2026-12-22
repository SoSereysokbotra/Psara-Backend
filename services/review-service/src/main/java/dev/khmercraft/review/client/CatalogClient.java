package dev.khmercraft.review.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Product existence lookup against {@code catalog-service}. */
@Component
public class CatalogClient {

    private static final Logger log = LoggerFactory.getLogger(CatalogClient.class);
    private static final String CATALOG_SERVICE = "catalog-service";

    private final RestClient catalogRestClient;
    private final ServiceTokens serviceTokens;

    public CatalogClient(RestClient catalogRestClient, ServiceTokens serviceTokens) {
        this.catalogRestClient = catalogRestClient;
        this.serviceTokens = serviceTokens;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProductSummary(UUID id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProductsResponse(List<ProductSummary> products) {
    }

    public void requireProductExists(UUID productId) {
        ProductsResponse response;
        try {
            response = Objects.requireNonNull(
                    catalogRestClient.post()
                            .uri("/internal/products/batch")
                            .header(ServiceTokens.HEADER, serviceTokens.mint(CATALOG_SERVICE))
                            .body(Map.of("ids", List.of(productId)))
                            .retrieve()
                            .body(ProductsResponse.class),
                    "empty product batch response");
        } catch (RestClientException | NullPointerException failed) {
            log.warn("catalog-service lookup failed for {}: {}", productId, failed.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Catalog service is temporarily unavailable");
        }
        boolean exists = response.products() != null
                && response.products().stream().anyMatch(p -> productId.equals(p.id()));
        if (!exists) {
            throw new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, "Product not found");
        }
    }
}
