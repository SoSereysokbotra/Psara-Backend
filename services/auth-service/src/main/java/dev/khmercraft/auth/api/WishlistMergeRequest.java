package dev.khmercraft.auth.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Anonymous-wishlist merge body (spec §20.16): at most 200 product ids (Q-13). */
public record WishlistMergeRequest(
        @NotNull(message = "Product ids are required")
        @Size(max = 200, message = "At most 200 product ids can be merged")
        List<@NotNull(message = "Product ids must not contain null") UUID> productIds) {
}
