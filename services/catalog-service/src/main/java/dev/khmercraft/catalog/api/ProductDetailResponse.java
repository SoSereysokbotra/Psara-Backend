package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.ProductImage;
import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.common.domain.MediaUrl;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A product page, spec §19.6: the list fields with image URLs filled in, plus related products. */
public record ProductDetailResponse(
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
        @LegacyTimestamp Instant updatedAt,
        List<ProductResponse> related) {

    public static ProductDetailResponse from(Product product, List<Product> related) {
        return new ProductDetailResponse(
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
                product.mainImage().orElse(null),
                imageUrls(product),
                product.getVariants().stream().map(ProductVariantResponse::from).toList(),
                product.getRating(),
                product.getReviewCount(),
                product.getStock(),
                product.getWarehouseId(),
                product.getSoldCount(),
                product.getStatus().name(),
                product.cardImage().isPresent(),
                product.getCreatedAt(),
                product.getUpdatedAt(),
                related.stream().map(ProductResponse::from).toList());
    }

    static List<String> imageUrls(Product product) {
        return product.getImages().stream()
                .map(ProductImage::getUrl)
                .map(MediaUrl::publicOrNull)
                .filter(Objects::nonNull)
                .toList();
    }
}
