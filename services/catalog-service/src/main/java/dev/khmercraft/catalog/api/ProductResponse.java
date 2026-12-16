package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.common.api.LegacyTimestamp;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A product in a list, spec §19.6: {@code image} is always null and both collections are empty, so a
 * page stays small. The client loads a card's photo from {@code /api/products/{id}/image} when
 * {@code hasImage} is true.
 */
public record ProductResponse(
        UUID id,
        String name,
        String slug,
        String description,
        BigDecimal price,
        BigDecimal compareAtPrice,
        String category,
        String subcategory,
        UUID sellerId,
        String sellerName,
        String storeName,
        String location,
        String image,
        List<String> images,
        List<ProductVariantResponse> variants,
        BigDecimal rating,
        int reviewCount,
        int stock,
        UUID warehouseId,
        int soldCount,
        String status,
        boolean hasImage,
        @LegacyTimestamp Instant createdAt,
        @LegacyTimestamp Instant updatedAt) {

    public static ProductResponse from(Product product) {
        return new ProductResponse(
                product.getId(),
                product.getName(),
                product.getSlug(),
                product.getDescription(),
                product.getPrice(),
                product.getCompareAtPrice(),
                product.getCategory(),
                product.getSubcategory(),
                product.getStoreId(),
                product.getSellerName(),
                product.getStoreName(),
                product.getLocation(),
                null,
                List.of(),
                List.of(),
                product.getRating(),
                product.getReviewCount(),
                product.getStock(),
                product.getWarehouseId(),
                product.getSoldCount(),
                product.getStatus().name(),
                product.hasImage(),
                product.getCreatedAt(),
                product.getUpdatedAt());
    }
}
