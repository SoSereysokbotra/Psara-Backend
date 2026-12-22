package dev.khmercraft.catalog.service;

import dev.khmercraft.catalog.domain.Product;
import java.math.BigDecimal;
import java.util.UUID;

/** Outbox event payloads emitted by {@code catalog-service}. */
public final class CatalogEvents {

    private CatalogEvents() {
    }

    public record ProductEventData(
            UUID productId,
            UUID storeId,
            UUID sellerUserId,
            String name,
            String slug,
            BigDecimal price,
            String category,
            String status,
            int stock) {

        public static ProductEventData from(Product product) {
            return new ProductEventData(
                    product.getId(),
                    product.getStoreId(),
                    product.getSellerUserId(),
                    product.getName(),
                    product.getSlug(),
                    product.getPrice(),
                    product.getCategory(),
                    product.getStatus().name(),
                    product.getStock());
        }
    }

    public record StockChangedEventData(
            UUID productId,
            UUID storeId,
            int previousStock,
            int newStock,
            int delta) {
    }
}
