package dev.khmercraft.store.api;

import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.domain.StoreAppearance;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** What the owner sees of their own store. */
public record OwnerStoreResponse(
        UUID id,
        String slug,
        String storeName,
        String storeDescription,
        String storeTagline,
        String announcement,
        String theme,
        StoreAppearance appearance,
        boolean showContact,
        List<UUID> featuredProductIds,
        String location,
        String phoneNumber,
        String logoUrl,
        String bannerUrl,
        String subscriptionPlan,
        @LegacyTimestamp Instant planExpiresAt,
        String onboardingStatus,
        String verificationStatus,
        @LegacyTimestamp Instant verifiedAt,
        String category,
        BigDecimal rating,
        int reviewCount) {

    public static OwnerStoreResponse from(Store store) {
        return new OwnerStoreResponse(
                store.getId(),
                store.getSlug(),
                store.getStoreName(),
                store.getDescription(),
                store.getTagline(),
                store.getAnnouncement(),
                store.getTheme().name(),
                store.getAppearance(),
                store.isShowContact(),
                store.getFeaturedProductIds(),
                store.getLocation(),
                store.getPhoneNumber(),
                MediaUrl.publicOrNull(store.getAvatarUrl()),
                MediaUrl.publicOrNull(store.getBannerUrl()),
                store.getSubscriptionPlan().name(),
                store.getPlanExpiresAt(),
                store.getOnboardingStatus().name(),
                store.getVerificationStatus().name(),
                store.getVerifiedAt(),
                store.getCategory(),
                store.getRating(),
                store.getReviewCount());
    }
}
