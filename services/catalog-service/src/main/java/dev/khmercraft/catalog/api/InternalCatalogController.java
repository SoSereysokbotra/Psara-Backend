package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.domain.CatalogNames;
import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.SellerTotals;
import dev.khmercraft.catalog.service.InternalCatalogService;
import dev.khmercraft.catalog.service.StockReservationService;
import dev.khmercraft.catalog.service.StockReservationService.ReserveLineInput;
import dev.khmercraft.catalog.service.StockReservationService.ReservedLine;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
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
    private final StockReservationService stockReservations;

    public InternalCatalogController(InternalCatalogService catalog, StockReservationService stockReservations) {
        this.catalog = catalog;
        this.stockReservations = stockReservations;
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

    public record StoreIds(List<UUID> storeIds) {
    }

    public record StoreProductCounts(List<Count> counts) {

        public record Count(UUID storeId, long count) {
        }
    }

    /** Products that are not archived, per store (admin sellers list, P12-T12). */
    @PostMapping("/internal/admin/product-counts")
    public StoreProductCounts productCounts(@RequestBody StoreIds request) {
        return new StoreProductCounts(catalog.productCounts(request.storeIds()).entrySet().stream()
                .map(entry -> new StoreProductCounts.Count(entry.getKey(), entry.getValue())).toList());
    }

    /** Sellers with a published product, best selling first. */
    @GetMapping("/internal/sellers")
    public SellerSummaries sellers() {
        return new SellerSummaries(catalog.sellers().stream().map(SellerSummary::from).toList());
    }

    public record ReserveStockLine(@NotNull UUID productId, @Min(1) int quantity) {
    }

    public record ReserveStockRequest(@NotNull UUID orderId, @NotEmpty List<@Valid ReserveStockLine> lines) {
    }

    public record ReserveStockResponse(List<ReservedLine> lines) {
    }

    public record ReleaseStockRequest(@NotNull UUID orderId, List<ReserveStockLine> lines) {
    }

    public record ReleaseStockResponse(boolean released) {
    }

    /** Atomically reserve stock for an order, idempotent per orderId (§20.17). */
    @PostMapping("/internal/stock/reserve")
    public ReserveStockResponse reserveStock(@Valid @RequestBody ReserveStockRequest request) {
        List<ReserveLineInput> inputs = request.lines().stream()
                .map(line -> new ReserveLineInput(line.productId(), line.quantity()))
                .toList();
        return new ReserveStockResponse(stockReservations.reserve(request.orderId(), inputs));
    }

    /** Idempotently release stock reserved for an order (§20.17). */
    @PostMapping("/internal/stock/release")
    public ReleaseStockResponse releaseStock(@Valid @RequestBody ReleaseStockRequest request) {
        return new ReleaseStockResponse(stockReservations.release(request.orderId()));
    }
}
