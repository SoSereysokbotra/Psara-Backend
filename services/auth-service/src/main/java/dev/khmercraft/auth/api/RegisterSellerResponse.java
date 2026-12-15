package dev.khmercraft.auth.api;

import java.util.UUID;

/**
 * Seller registration body (spec §19.6): the auth success fields plus the store the account asked
 * for. The store is an intent, not a persisted row (Q-26): its {@code id} is final, while
 * {@code slug} may gain a collision suffix when store-service creates the store (Q-58).
 */
public record RegisterSellerResponse(
        String message, AuthSuccessResponse.AuthUser user, String token, String accessToken, Store store) {

    public record Store(UUID id, String slug, String storeName) {
    }
}
