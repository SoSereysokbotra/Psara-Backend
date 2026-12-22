package dev.khmercraft.review.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.review.domain.Review;
import dev.khmercraft.review.service.ReviewService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Verified-purchase reviews, seller replies, and flagging (§20.6). */
@Tag(name = "Reviews")
@RestController
public class ReviewController {

    private final ReviewService reviews;

    public ReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateReviewRequest(
            UUID orderId,
            UUID productId,
            Integer rating,
            String comment,
            List<String> images,
            Boolean verifiedPurchase) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReplyRequest(String response) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FlagRequest(String reason) {
    }

    public record FlagResponse(boolean flagged) {
    }

    public record SellerReviewListResponse(
            List<ReviewResponse> reviews,
            long total,
            int page,
            int limit,
            int totalPages) {

        static SellerReviewListResponse from(Page<Review> result, int page, int limit) {
            return new SellerReviewListResponse(
                    result.getContent().stream().map(ReviewResponse::from).toList(),
                    result.getTotalElements(),
                    page,
                    limit,
                    Math.max(1, result.getTotalPages()));
        }
    }

    @Operation(summary = "Create a verified-purchase review")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping({"/api/reviews", "/api/v1/reviews"})
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewResponse create(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestBody CreateReviewRequest request) {
        return ReviewResponse.from(reviews.create(
                caller,
                request.orderId(),
                request.productId(),
                request.rating(),
                request.comment(),
                request.images(),
                request.verifiedPurchase()));
    }

    @Operation(summary = "List approved reviews for a product")
    @SecurityRequirements
    @GetMapping({"/api/products/{id}/reviews", "/api/v1/products/{id}/reviews"})
    public ProductReviewListResponse productReviews(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "newest") String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int limit) {
        return ProductReviewListResponse.from(reviews.listForProduct(id, sort, page, limit), page, limit);
    }

    @Operation(summary = "List reviews for the caller's store")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping({"/api/sellers/my-stores/{storeId}/reviews", "/api/v1/sellers/my-stores/{storeId}/reviews"})
    public SellerReviewListResponse sellerReviews(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @RequestParam(required = false) Integer rating,
            @RequestParam(defaultValue = "newest") String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int limit) {
        return SellerReviewListResponse.from(
                reviews.listForSeller(caller, storeId, rating, sort, page, limit), page, limit);
    }

    @Operation(summary = "Reply to a review of the caller's store (single reply; 409 on repeat)")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping({
        "/api/sellers/my-stores/{storeId}/reviews/{reviewId}/reply",
        "/api/v1/sellers/my-stores/{storeId}/reviews/{reviewId}/reply"
    })
    public ReviewResponse reply(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @PathVariable UUID reviewId,
            @RequestBody ReplyRequest request) {
        return ReviewResponse.from(reviews.reply(caller, storeId, reviewId, request.response()));
    }

    @Operation(summary = "Flag a review of the caller's store")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping({
        "/api/sellers/my-stores/{storeId}/reviews/{reviewId}/flag",
        "/api/v1/sellers/my-stores/{storeId}/reviews/{reviewId}/flag"
    })
    public FlagResponse flag(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @PathVariable UUID reviewId,
            @RequestBody(required = false) FlagRequest request) {
        reviews.flag(caller, storeId, reviewId, request == null ? null : request.reason());
        return new FlagResponse(true);
    }
}
