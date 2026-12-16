package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.domain.MediaUrl;
import dev.khmercraft.catalog.domain.ProductVariant;

/**
 * A presentation variant. {@code imageUrl} is the name in spec §19.6; {@code image} carries the same
 * value because the Angular product page reads that name (A-3, Q-62).
 */
public record ProductVariantResponse(String label, String image, String imageUrl) {

    static ProductVariantResponse from(ProductVariant variant) {
        String url = MediaUrl.publicOrNull(variant.getImageUrl());
        return new ProductVariantResponse(variant.getLabel(), url, url);
    }
}
