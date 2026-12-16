package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.domain.CatalogNames;
import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.SellerTotals;
import dev.khmercraft.catalog.service.InternalCatalogService;
import io.swagger.v3.oas.annotations.Hidden;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Product data for other services (§20.17). The platform admits only callers with a service token.
 * Not in the exported OpenAPI document, which describes the public API; the contract is
 * {@code contracts/fixtures/internal}.
 */
@Hidden
@RestController
public class InternalCatalogController {

    private final InternalCatalogService catalog;

    public InternalCatalogController(InternalCatalogService catalog) {
        this.catalog = catalog;
    }

    public record ProductIds(List<UUID> ids) {
    }

    public record ProductSummary(
            UUID id, String name, String slug, BigDecimal price, String image, int stock, String status,
            UUID sellerId, String sellerName, String storeName, String category, String description) {

        private static ProductSummary from(Product product) {
            return new ProductSummary(product.getId(), product.getName(), product.getSlug(), product.getPrice(),
                    product.mainImage().orElse(null), product.getStock(), product.getStatus().name(),
                    product.getStoreId(), product.getSellerName(), product.getStoreName(), product.getCategory(),
                    product.getDescription());
        }
    }

    public record ProductSummaries(List<ProductSummary> products) {
    }

    public record SellerSummary(
            UUID sellerUserId, String slug, String sellerName, String storeName, String location, long productCount,
            BigDecimal rating, long reviewCount, long soldCount) {

        private static SellerSummary from(SellerTotals seller) {
            return new SellerSummary(seller.getSellerUserId(), CatalogNames.slugOf(seller.getSellerName()),
                    seller.getSellerName(), seller.getStoreName(), seller.getLocation(), seller.getProductCount(),
                    seller.getRating(), seller.getReviewCount(), seller.getSoldCount());
        }
    }

    public record SellerSummaries(List<SellerSummary> sellers) {
    }

    /** Products of any status, so the caller decides what a draft means to it. Unknown ids are left out. */
    @PostMapping("/internal/products/batch")
    public ProductSummaries products(@RequestBody ProductIds request) {
        return new ProductSummaries(catalog.products(request.ids()).stream().map(ProductSummary::from).toList());
    }

    /** Sellers with a published product, best selling first. */
    @GetMapping("/internal/sellers")
    public SellerSummaries sellers() {
        return new SellerSummaries(catalog.sellers().stream().map(SellerSummary::from).toList());
    }
}
