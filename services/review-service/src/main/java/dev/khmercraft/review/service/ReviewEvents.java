package dev.khmercraft.review.service;

import java.math.BigDecimal;
import java.util.UUID;

/** Outbox event payloads emitted by {@code review-service}. */
public final class ReviewEvents {

    private ReviewEvents() {
    }

    public record ReviewCreatedData(
            UUID reviewId,
            UUID productId,
            UUID storeId,
            UUID orderId,
            UUID buyerId,
            int rating) {
    }

    public record ReviewRepliedData(
            UUID reviewId,
            UUID productId,
            UUID storeId,
            UUID buyerId) {
    }

    public record ReviewFlaggedData(
            UUID reviewId,
            UUID productId,
            UUID storeId,
            String reason) {
    }

    public record ReviewAggregateUpdatedData(
            UUID productId,
            UUID storeId,
            BigDecimal rating,
            long reviewCount,
            BigDecimal storeRating,
            long storeReviewCount) {
    }
}
