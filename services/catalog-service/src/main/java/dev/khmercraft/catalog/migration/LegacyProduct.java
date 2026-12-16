package dev.khmercraft.catalog.migration;

import dev.khmercraft.catalog.domain.ProductStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One legacy product, converted to the catalog schema. */
record LegacyProduct(
        UUID id,
        String legacyId,
        UUID storeId,
        UUID sellerUserId,
        String sellerName,
        String storeName,
        String name,
        String slug,
        String description,
        BigDecimal price,
        BigDecimal compareAtPrice,
        String category,
        String subcategory,
        UUID storeCategoryId,
        UUID storeSubcategoryId,
        String location,
        String imageUrl,
        String thumbnailUrl,
        ProductStatus status,
        BigDecimal rating,
        int reviewCount,
        int stock,
        int soldCount,
        UUID warehouseId,
        Instant createdAt,
        Instant updatedAt,
        List<Image> images,
        List<Variant> variants) {

    record Image(UUID id, String url) {
    }

    record Variant(UUID id, String label, String imageUrl) {
    }
}
