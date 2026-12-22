package dev.khmercraft.store.service;

import dev.khmercraft.store.domain.Store;
import java.util.UUID;

/** Outbox event payloads emitted by {@code store-service}. */
public final class StoreEvents {

    private StoreEvents() {
    }

    public record StoreCreatedData(UUID storeId, UUID ownerId, String name, String slug) {

        public static StoreCreatedData from(Store store) {
            return new StoreCreatedData(store.getId(), store.getUserId(), store.getStoreName(), store.getSlug());
        }
    }

    public record StoreEventData(
            UUID storeId,
            UUID ownerUserId,
            String storeName,
            String slug,
            String subscriptionPlan,
            String verificationStatus) {

        public static StoreEventData from(Store store) {
            return new StoreEventData(
                    store.getId(),
                    store.getUserId(),
                    store.getStoreName(),
                    store.getSlug(),
                    store.getSubscriptionPlan().name(),
                    store.getVerificationStatus().name());
        }
    }

    public record ApplicationDecisionEventData(
            UUID applicationId,
            UUID userId,
            String decision,
            String rejectionReason) {
    }
}
