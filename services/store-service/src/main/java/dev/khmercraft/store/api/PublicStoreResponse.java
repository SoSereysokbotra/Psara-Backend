package dev.khmercraft.store.api;

import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.domain.StoreAppearance;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What any shopper sees of a store (STORE-2). This list of fields is the allowlist: the owner's user
 * id, the store's KHQR account, the payment method and everything from the application stay private.
 * {@code phoneNumber} is filled only when the seller chose to show it.
 */
public record PublicStoreResponse(
        UUID id,
        String slug,
        String name,
        String location,
        BigDecimal rating,
        int reviewCount,
        String categoryName,
        String description,
        String tagline,
        String announcement,
        String theme,
        StoreAppearance appearance,
        String phoneNumber,
        boolean showContact,
        List<UUID> featuredProductIds,
        String logoUrl,
        String bannerUrl,
        boolean isVerified,
        @LegacyTimestamp Instant verifiedAt,
        String verificationExplanation,
        String subscriptionPlan,
        @LegacyTimestamp Instant planExpiresAt,
        boolean isPaidPlan) {

    private static final String VERIFIED_MEANING = "KhmerCraft has reviewed and approved this seller's profile, "
            + "contact information and store information.";

    public static PublicStoreResponse from(Store store, Instant now) {
        return new PublicStoreResponse(
                store.getId(),
                store.getSlug(),
                store.getStoreName(),
                store.getLocation(),
                store.getRating(),
                store.getReviewCount(),
                store.getCategory(),
                store.getDescription(),
                store.getTagline(),
                store.getAnnouncement(),
                store.getTheme().name(),
                store.getAppearance(),
                store.isShowContact() ? store.getPhoneNumber() : null,
                store.isShowContact(),
                store.getFeaturedProductIds(),
                MediaUrl.publicOrNull(store.getAvatarUrl()),
                MediaUrl.publicOrNull(store.getBannerUrl()),
                store.isVerified(),
                store.getVerifiedAt(),
                store.isVerified() ? VERIFIED_MEANING : null,
                store.getSubscriptionPlan().name(),
                store.getPlanExpiresAt(),
                store.isOnPaidPlan(now));
    }
}
