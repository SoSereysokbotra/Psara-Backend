package dev.khmercraft.share.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * catalog-service's public product routes. They answer published ({@code ACTIVE}) products only, so a draft or
 * archived product looks the same as a missing one, as the legacy share page wanted.
 */
@Component
public class CatalogClient {

    /** As many products as one catalog page holds; the cover photo is looked for among them. */
    public static final int PAGE_LIMIT = 60;

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Product(UUID id, String name, String description, BigDecimal price, String category,
            String subcategory, String storeName, String sellerName, boolean hasImage) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProductPage(List<Product> products, long total) {

        public ProductPage {
            products = products == null ? List.of() : List.copyOf(products);
        }
    }

    private final RestClient catalogRestClient;

    public CatalogClient(RestClient catalogRestClient) {
        this.catalogRestClient = catalogRestClient;
    }

    public Optional<Product> product(UUID productId) {
        try {
            return Optional.of(Objects.requireNonNull(catalogRestClient.get()
                    .uri("/api/products/{id}", productId)
                    .retrieve()
                    .body(Product.class), "empty product"));
        } catch (HttpClientErrorException.NotFound notFound) {
            return Optional.empty();
        } catch (RestClientException | NullPointerException failed) {
            throw new UpstreamUnavailableException("catalog-service did not answer for a product", failed);
        }
    }

    /** A store's published products, newest first, optionally of one category and sub-category. */
    public ProductPage storeProducts(UUID storeId, String category, String subcategory) {
        try {
            return Objects.requireNonNull(catalogRestClient.get()
                    .uri(builder -> {
                        builder.path("/api/products").queryParam("storeId", storeId)
                                .queryParam("sort", "newest").queryParam("limit", PAGE_LIMIT);
                        if (category != null) {
                            builder.queryParam("category", "{category}");
                        }
                        if (subcategory != null) {
                            builder.queryParam("subcategory", "{subcategory}");
                        }
                        return builder.build(Map.of(
                                "category", category == null ? "" : category,
                                "subcategory", subcategory == null ? "" : subcategory));
                    })
                    .retrieve()
                    .body(ProductPage.class), "empty product page");
        } catch (RestClientException | NullPointerException failed) {
            throw new UpstreamUnavailableException("catalog-service did not answer for a store's products", failed);
        }
    }
}
