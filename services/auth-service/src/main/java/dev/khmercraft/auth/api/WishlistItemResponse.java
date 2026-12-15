package dev.khmercraft.auth.api;

import dev.khmercraft.auth.domain.WishlistItem;
import java.time.Instant;
import java.util.UUID;

/**
 * One wishlist entry. The identity-owned fields are complete; the §19.6 product summary fields are
 * composed once catalog-service exists in P2 (Q-53), so they are not invented here (A-5).
 */
public record WishlistItemResponse(UUID productId, Instant addedAt) {

    public static WishlistItemResponse of(WishlistItem item) {
        return new WishlistItemResponse(item.getProductId(), item.getCreatedAt());
    }
}
