package dev.khmercraft.cart.api;

import dev.khmercraft.common.api.MoneyResponse;
import java.util.UUID;

public record V1CartItemResponse(
        UUID id,
        UUID productId,
        String productName,
        String productSlug,
        String productImage,
        UUID sellerId,
        String sellerName,
        String storeName,
        MoneyResponse price,
        int quantity,
        MoneyResponse subtotal,
        Integer stock,
        String status) {

    static V1CartItemResponse from(CartItemResponse item) {
        return new V1CartItemResponse(
                item.id(),
                item.productId(),
                item.productName(),
                item.productSlug(),
                item.productImage(),
                item.sellerId(),
                item.sellerName(),
                item.storeName(),
                MoneyResponse.usd(item.price()),
                item.quantity(),
                MoneyResponse.usd(item.subtotal()),
                item.stock(),
                item.status());
    }
}
