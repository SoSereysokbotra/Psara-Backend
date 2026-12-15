package dev.khmercraft.auth.api;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Add-to-wishlist body (spec §20.16). */
public record WishlistAddRequest(
        @NotNull(message = "Product id is required") UUID productId) {
}
