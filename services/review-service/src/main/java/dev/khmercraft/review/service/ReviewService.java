package dev.khmercraft.review.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.review.client.CatalogClient;
import dev.khmercraft.review.client.OrderClient;
import dev.khmercraft.review.client.StoreClient;
import dev.khmercraft.review.domain.Review;
import dev.khmercraft.review.domain.ReviewImage;
import dev.khmercraft.review.domain.ReviewModerationStatus;
import dev.khmercraft.review.repo.ReviewRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verified-purchase review creation, eligibility checks, seller replies, flagging, and
 * rating aggregate recomputation (BR-34 to BR-37, §20.6).
 */
@Service
public class ReviewService {

    private static final int MAX_IMAGES = 6;
    private static final int MAX_IMAGE_URL_LENGTH = 2048;
    private static final int MAX_COMMENT = 2000;
    private static final int MAX_LIMIT = 100;

    private final ReviewRepository reviews;
    private final OrderClient orders;
    private final StoreClient stores;
    private final CatalogClient catalog;
    private final Outbox outbox;
    private final IdGenerator ids;
    private final Clock clock;

    public ReviewService(
            ReviewRepository reviews,
            OrderClient orders,
            StoreClient stores,
            CatalogClient catalog,
            Outbox outbox,
            IdGenerator ids,
            Clock clock) {
        this.reviews = reviews;
        this.orders = orders;
        this.stores = stores;
        this.catalog = catalog;
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
    }

    public record ProductReviewsResult(
            Page<Review> page,
            Map<Integer, Long> ratingBreakdown) {
    }

    @Transactional
    public Review create(
            CurrentUser caller,
            UUID orderId,
            UUID productId,
            Integer rating,
            String rawComment,
            List<String> rawImages,
            Boolean verifiedPurchase) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (verifiedPurchase != null) {
            errors.put("verifiedPurchase", "is server-derived and must not be provided");
        }
        if (orderId == null) {
            errors.put("orderId", "is required");
        }
        if (productId == null) {
            errors.put("productId", "is required");
        }
        if (rating == null || rating < 1 || rating > 5) {
            errors.put("rating", "must be between 1 and 5");
        }
        String comment = rawComment == null ? null : rawComment.trim();
        if (comment == null || comment.isEmpty() || comment.length() > MAX_COMMENT) {
            errors.put("comment", "must be 1-2000 characters");
        }
        List<String> imageUrls = validateImageUrls(rawImages, errors);
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid review payload", errors);
        }

        OrderClient.OrderSnapshot order = orders.getOrder(orderId);
        if (!caller.id().equals(order.buyerId())) {
            throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found");
        }
        OrderClient.OrderItemSnapshot item = order.items() == null ? null : order.items().stream()
                .filter(candidate -> productId.equals(candidate.productId()))
                .findFirst()
                .orElse(null);
        if (item == null) {
            throw new PlatformException(ErrorCode.ORDER_ITEM_NOT_FOUND, "Product was not part of this order");
        }
        if (!"DELIVERED".equals(order.orderStatus())) {
            throw new PlatformException(ErrorCode.ORDER_NOT_DELIVERED,
                    "Order must be delivered before reviewing");
        }
        if (reviews.existsByBuyerIdAndOrderIdAndProductId(caller.id(), orderId, productId)) {
            throw new PlatformException(ErrorCode.ALREADY_REVIEWED,
                    "You have already reviewed this product for this order");
        }

        Instant now = clock.instant();
        Review review = new Review(
                ids.nextId(),
                caller.id(),
                abbreviateBuyerName(order.buyerName()),
                item.sellerId(),
                productId,
                item.productName(),
                orderId,
                item.productId(),
                rating,
                comment,
                true,
                ReviewModerationStatus.APPROVED,
                now);
        for (String url : imageUrls) {
            review.addImage(new ReviewImage(ids.nextId(), review, url));
        }

        Review saved;
        try {
            saved = reviews.saveAndFlush(review);
        } catch (DataIntegrityViolationException duplicate) {
            throw new PlatformException(ErrorCode.ALREADY_REVIEWED,
                    "You have already reviewed this product for this order");
        }

        outbox.append(new OutboxMessage(
                "review", saved.getId(), "review.created.v1",
                new ReviewEvents.ReviewCreatedData(
                        saved.getId(), saved.getProductId(), saved.getStoreId(),
                        saved.getOrderId(), saved.getBuyerId(), saved.getRating()),
                "review-create-" + saved.getId()));

        publishAggregateUpdate(saved.getProductId(), saved.getStoreId());
        return saved;
    }

    @Transactional(readOnly = true)
    public ProductReviewsResult listForProduct(UUID productId, String sort, int page, int limit) {
        if (page < 1 || limit < 1 || limit > MAX_LIMIT) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid pagination",
                    Map.of("pagination", "page >= 1 and 1 <= limit <= 100"));
        }
        catalog.requireProductExists(productId);
        Sort orderBy = parseProductSort(sort);
        Page<Review> found = reviews.findByProductIdAndModerationStatus(
                productId, ReviewModerationStatus.APPROVED, PageRequest.of(page - 1, limit, orderBy));
        Map<Integer, Long> breakdown = new LinkedHashMap<>();
        for (int star = 1; star <= 5; star++) {
            breakdown.put(star, 0L);
        }
        for (Object[] row : reviews.countApprovedRatingsByProduct(productId, ReviewModerationStatus.APPROVED)) {
            int star = ((Number) row[0]).intValue();
            long count = ((Number) row[1]).longValue();
            breakdown.put(star, count);
        }
        return new ProductReviewsResult(found, breakdown);
    }

    @Transactional(readOnly = true)
    public Page<Review> listForSeller(
            CurrentUser caller, UUID storeId, Integer rating, String sort, int page, int limit) {
        if (page < 1 || limit < 1 || limit > MAX_LIMIT) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid pagination",
                    Map.of("pagination", "page >= 1 and 1 <= limit <= 100"));
        }
        if (rating != null && (rating < 1 || rating > 5)) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid rating filter",
                    Map.of("rating", "must be between 1 and 5"));
        }
        stores.requireOwnedStore(storeId, caller.id(), caller.hasRole("ADMIN"));
        Sort orderBy = parseSellerSort(sort);
        PageRequest pageRequest = PageRequest.of(page - 1, limit, orderBy);
        if (rating != null) {
            return reviews.findByStoreIdAndRating(storeId, rating, pageRequest);
        }
        return reviews.findByStoreId(storeId, pageRequest);
    }

    @Transactional
    public Review reply(CurrentUser caller, UUID storeId, UUID reviewId, String rawResponse) {
        String response = rawResponse == null ? null : rawResponse.trim();
        if (response == null || response.isEmpty() || response.length() > MAX_COMMENT) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid reply",
                    Map.of("response", "must be 1-2000 characters"));
        }
        stores.requireOwnedStore(storeId, caller.id(), caller.hasRole("ADMIN"));
        Review review = reviews.findByIdAndStoreId(reviewId, storeId)
                .orElseThrow(() -> new PlatformException(ErrorCode.REVIEW_NOT_FOUND, "Review not found"));
        if (review.getSellerResponse() != null) {
            throw new PlatformException(ErrorCode.ALREADY_REPLIED, "Review already has a seller response");
        }
        review.reply(response, clock.instant());
        Review saved = reviews.save(review);
        outbox.append(new OutboxMessage(
                "review", saved.getId(), "review.replied.v1",
                new ReviewEvents.ReviewRepliedData(
                        saved.getId(), saved.getProductId(), saved.getStoreId(), saved.getBuyerId()),
                "review-reply-" + saved.getId()));
        return saved;
    }

    @Transactional
    public void flag(CurrentUser caller, UUID storeId, UUID reviewId, String reason) {
        stores.requireOwnedStore(storeId, caller.id(), caller.hasRole("ADMIN"));
        Review review = reviews.findByIdAndStoreId(reviewId, storeId)
                .orElseThrow(() -> new PlatformException(ErrorCode.REVIEW_NOT_FOUND, "Review not found"));
        review.flag(clock.instant());
        Review saved = reviews.save(review);
        outbox.append(new OutboxMessage(
                "review", saved.getId(), "review.flagged.v1",
                new ReviewEvents.ReviewFlaggedData(
                        saved.getId(),
                        saved.getProductId(),
                        saved.getStoreId(),
                        reason == null ? null : reason.trim()),
                "review-flag-" + saved.getId() + "-" + ids.nextId()));
    }

    @Transactional
    public void moderate(UUID reviewId, ReviewModerationStatus status) {
        Review review = reviews.findById(reviewId)
                .orElseThrow(() -> new PlatformException(ErrorCode.REVIEW_NOT_FOUND, "Review not found"));
        review.moderate(status, clock.instant());
        reviews.save(review);
        publishAggregateUpdate(review.getProductId(), review.getStoreId());
    }

    private void publishAggregateUpdate(UUID productId, UUID storeId) {
        Aggregate productAgg = computeAggregate(reviews.sumAndCountForProduct(productId, ReviewModerationStatus.APPROVED));
        Aggregate storeAgg = computeAggregate(reviews.sumAndCountForStore(storeId, ReviewModerationStatus.APPROVED));
        outbox.append(new OutboxMessage(
                "review-aggregate",
                productId,
                "review.aggregate.updated.v1",
                new ReviewEvents.ReviewAggregateUpdatedData(
                        productId, storeId, productAgg.average(), productAgg.count(),
                        storeAgg.average(), storeAgg.count()),
                "review-agg-" + productId + "-" + ids.nextId()));
    }

    private record Aggregate(BigDecimal average, long count) {
    }

    private static Aggregate computeAggregate(List<Object[]> rows) {
        if (rows.isEmpty()) {
            return new Aggregate(BigDecimal.ZERO.setScale(1, RoundingMode.HALF_UP), 0L);
        }
        Object[] row = rows.getFirst();
        long sum = ((Number) row[0]).longValue();
        long count = ((Number) row[1]).longValue();
        if (count == 0) {
            return new Aggregate(BigDecimal.ZERO.setScale(1, RoundingMode.HALF_UP), 0L);
        }
        BigDecimal avg = BigDecimal.valueOf(sum)
                .divide(BigDecimal.valueOf(count), 1, RoundingMode.HALF_UP);
        return new Aggregate(avg, count);
    }

    static String abbreviateBuyerName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "Customer";
        }
        String trimmed = rawName.trim();
        String[] parts = trimmed.split("\\s+");
        if (parts.length == 1) {
            return parts[0];
        }
        String last = parts[parts.length - 1];
        return parts[0] + " " + last.substring(0, 1).toUpperCase(Locale.ROOT) + ".";
    }

    private static List<String> validateImageUrls(List<String> rawImages, Map<String, String> errors) {
        if (rawImages == null || rawImages.isEmpty()) {
            return List.of();
        }
        if (rawImages.size() > MAX_IMAGES) {
            errors.put("images", "must have at most 6 URLs");
            return List.of();
        }
        java.util.ArrayList<String> cleaned = new java.util.ArrayList<>(rawImages.size());
        for (int i = 0; i < rawImages.size(); i++) {
            String raw = rawImages.get(i);
            if (raw == null || raw.isBlank() || raw.trim().length() > MAX_IMAGE_URL_LENGTH) {
                errors.put("images[" + i + "]", "must be a non-blank URL of at most 2048 characters");
                continue;
            }
            String url = MediaUrl.publicOrNull(raw.trim());
            if (url == null) {
                errors.put("images[" + i + "]", "must be an http/https URL (data URIs are not allowed)");
                continue;
            }
            cleaned.add(url);
        }
        return cleaned;
    }

    private static Sort parseProductSort(String sort) {
        if (sort == null || sort.isBlank() || "newest".equalsIgnoreCase(sort)) {
            return Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id"));
        }
        return switch (sort.trim().toLowerCase(Locale.ROOT)) {
            case "oldest" -> Sort.by(Sort.Direction.ASC, "createdAt").and(Sort.by("id"));
            case "highest" -> Sort.by(Sort.Direction.DESC, "rating")
                    .and(Sort.by(Sort.Direction.DESC, "createdAt"));
            case "lowest" -> Sort.by(Sort.Direction.ASC, "rating")
                    .and(Sort.by(Sort.Direction.DESC, "createdAt"));
            default -> throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid sort",
                    Map.of("sort", "must be newest, oldest, highest or lowest"));
        };
    }

    private static Sort parseSellerSort(String sort) {
        if (sort == null || sort.isBlank() || "newest".equalsIgnoreCase(sort)) {
            return Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id"));
        }
        if ("oldest".equalsIgnoreCase(sort.trim())) {
            return Sort.by(Sort.Direction.ASC, "createdAt").and(Sort.by("id"));
        }
        throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid sort",
                Map.of("sort", "must be newest or oldest"));
    }
}
