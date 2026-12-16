package dev.khmercraft.cart.api;

import dev.khmercraft.cart.service.CatalogClient.CatalogProduct;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

public record CartItemResponse(
        UUID id,
        UUID productId,
        String productName,
        String productSlug,
        String productImage,
        UUID sellerId,
        String sellerName,
        String storeName,
        BigDecimal price,
        int quantity,
        BigDecimal subtotal,
        Integer stock,
        String status) {

    public static CartItemResponse unknown(UUID id, UUID productId, int quantity) {
        return new CartItemResponse(id, productId, null, null, null, null, null, null, null, quantity,
                null, null, "UNKNOWN");
    }

    public static CartItemResponse active(UUID id, int quantity, CatalogProduct product) {
        BigDecimal price = product.price().setScale(2, RoundingMode.HALF_UP);
        BigDecimal subtotal = price.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
        return new CartItemResponse(id, product.id(), product.name(), product.slug(), product.image(),
                product.sellerId(), product.sellerName(), product.storeName(), price, quantity, subtotal,
                product.stock(), product.status());
    }
}
