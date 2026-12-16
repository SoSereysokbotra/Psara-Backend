package dev.khmercraft.cart.api;

import dev.khmercraft.common.api.MoneyResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record V1CartResponse(
        UUID id,
        UUID userId,
        List<V1CartItemResponse> items,
        MoneyResponse subtotal,
        MoneyResponse deliveryFee,
        MoneyResponse total,
        int itemCount,
        Instant createdAt,
        Instant updatedAt) {

    public V1CartResponse {
        items = List.copyOf(items);
    }

    public static V1CartResponse from(CartResponse cart) {
        return new V1CartResponse(
                cart.id(),
                cart.userId(),
                cart.items().stream().map(V1CartItemResponse::from).toList(),
                MoneyResponse.usd(cart.subtotal()),
                MoneyResponse.usd(cart.deliveryFee()),
                MoneyResponse.usd(cart.total()),
                cart.itemCount(),
                cart.createdAt(),
                cart.updatedAt());
    }
}
