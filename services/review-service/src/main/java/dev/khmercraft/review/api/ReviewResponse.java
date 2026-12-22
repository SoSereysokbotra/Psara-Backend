package dev.khmercraft.review.api;

import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.review.domain.Review;
import dev.khmercraft.review.domain.ReviewImage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Review JSON per spec §19.6 / §20.6 (contains no buyer email, phone, or other PII). */
public record ReviewResponse(
        UUID id,
        String buyerName,
        UUID productId,
        String productName,
        int rating,
        String comment,
        List<String> images,
        boolean verifiedPurchase,
        String sellerResponse,
        @LegacyTimestamp Instant createdAt) {

    public static ReviewResponse from(Review review) {
        return new ReviewResponse(
                review.getId(),
                review.getBuyerName(),
                review.getProductId(),
                review.getProductName(),
                review.getRating(),
                review.getComment(),
                review.getImages().stream().map(ReviewImage::getUrl).toList(),
                review.isVerifiedPurchase(),
                review.getSellerResponse(),
                review.getCreatedAt());
    }
}
