package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.common.api.MoneyResponse;
import java.math.BigDecimal;
import java.util.UUID;

/** A product in a {@code /api/v1} list; money is a string amount with its currency. */
public record V1ProductResponse(
        UUID id,
        String name,
        String slug,
        String category,
        String subcategory,
        MoneyResponse price,
        String image,
        boolean hasImage,
        BigDecimal rating,
        int reviewCount,
        int stock,
        int soldCount) {

    public static V1ProductResponse from(Product product) {
        return new V1ProductResponse(
                product.getId(),
                product.getName(),
                product.getSlug(),
                product.getCategory(),
                product.getSubcategory(),
                MoneyResponse.usd(product.getPrice()),
                null,
                product.hasImage(),
                product.getRating(),
                product.getReviewCount(),
                product.getStock(),
                product.getSoldCount());
    }
}
