package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.common.api.MoneyResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A product page on {@code /api/v1}: the §19.6 fields with money as string amounts. */
public record V1ProductDetailResponse(
        UUID id,
        String name,
        String slug,
        String description,
        MoneyResponse price,
        MoneyResponse compareAtPrice,
        String category,
        String subcategory,
        UUID sellerId,
        String sellerName,
        String storeName,
        String location,
        String image,
        List<String> images,
        List<V1ProductVariantResponse> variants,
        BigDecimal rating,
        int reviewCount,
        int stock,
        UUID warehouseId,
        int soldCount,
        String status,
        boolean hasImage,
        Instant createdAt,
        Instant updatedAt,
        List<V1ProductResponse> related) {

    public record V1ProductVariantResponse(String label, String imageUrl) {
    }

    public static V1ProductDetailResponse from(Product product, List<Product> related) {
        return new V1ProductDetailResponse(
                product.getId(),
                product.getName(),
                product.getSlug(),
                product.getDescription(),
                MoneyResponse.usd(product.getPrice()),
                MoneyResponse.usd(product.getCompareAtPrice()),
                product.getCategory(),
                product.getSubcategory(),
                product.getStoreId(),
                product.getSellerName(),
                product.getStoreName(),
                product.getLocation(),
                product.mainImage().orElse(null),
                ProductDetailResponse.imageUrls(product),
                product.getVariants().stream()
                        .map(ProductVariantResponse::from)
                        .map(variant -> new V1ProductVariantResponse(variant.label(), variant.imageUrl()))
                        .toList(),
                product.getRating(),
                product.getReviewCount(),
                product.getStock(),
                product.getWarehouseId(),
                product.getSoldCount(),
                product.getStatus().name(),
                product.cardImage().isPresent(),
                product.getCreatedAt(),
                product.getUpdatedAt(),
                related.stream().map(V1ProductResponse::from).toList());
    }
}
