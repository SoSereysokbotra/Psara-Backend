package dev.khmercraft.cart.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record AddCartItemRequest(
        @NotNull UUID productId,
        @Min(1) @Max(999) Integer quantity) {

    public int normalizedQuantity() {
        return quantity == null ? 1 : quantity;
    }
}
