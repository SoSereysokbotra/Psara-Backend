package dev.khmercraft.review.api;

import dev.khmercraft.review.service.ReviewService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Product review list envelope (§19.6 / §20.6): {@code totalPages} is at least 1. */
public record ProductReviewListResponse(
        List<ReviewResponse> reviews,
        Map<String, Long> ratingBreakdown,
        long total,
        int page,
        int limit,
        int totalPages) {

    public static ProductReviewListResponse from(ReviewService.ProductReviewsResult result, int page, int limit) {
        Map<String, Long> breakdown = new LinkedHashMap<>();
        for (int star = 1; star <= 5; star++) {
            breakdown.put(String.valueOf(star), result.ratingBreakdown().getOrDefault(star, 0L));
        }
        return new ProductReviewListResponse(
                result.page().getContent().stream().map(ReviewResponse::from).toList(),
                breakdown,
                result.page().getTotalElements(),
                page,
                limit,
                Math.max(1, result.page().getTotalPages()));
    }
}
