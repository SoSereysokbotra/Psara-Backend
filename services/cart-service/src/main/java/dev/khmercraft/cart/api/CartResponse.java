package dev.khmercraft.cart.api;

import dev.khmercraft.cart.domain.Cart;
import dev.khmercraft.cart.domain.CartTotals;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CartResponse(
        UUID id,
        UUID userId,
        List<CartItemResponse> items,
        BigDecimal subtotal,
        BigDecimal deliveryFee,
        BigDecimal total,
        int itemCount,
        Instant createdAt,
        Instant updatedAt) {

    public CartResponse {
        items = List.copyOf(items);
    }

    public static CartResponse of(Cart cart, List<CartItemResponse> items, CartTotals totals, int itemCount) {
        return new CartResponse(cart.getId(), cart.getUserId(), items, totals.subtotal(), totals.deliveryFee(),
                totals.total(), itemCount, cart.getCreatedAt(), cart.getUpdatedAt());
    }
}
