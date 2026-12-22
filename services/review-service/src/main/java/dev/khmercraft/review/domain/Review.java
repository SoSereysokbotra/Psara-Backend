package dev.khmercraft.review.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Verified-purchase product review (§6.2). */
@Entity
@Table(name = "reviews")
public class Review {

    @Id
    private UUID id;

    @Column(name = "legacy_id", length = 24, unique = true)
    private String legacyId;

    @Column(name = "buyer_id", nullable = false)
    private UUID buyerId;

    @Column(name = "buyer_name", nullable = false, length = 160)
    private String buyerName;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "product_id", nullable = false)
    private UUID productId;

    @Column(name = "product_name", nullable = false, length = 200)
    private String productName;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "order_item_product_id", nullable = false)
    private UUID orderItemProductId;

    @Column(nullable = false)
    private int rating;

    @Column(nullable = false, length = 2000)
    private String comment;

    @Column(name = "verified_purchase", nullable = false)
    private boolean verifiedPurchase = true;

    @Enumerated(EnumType.STRING)
    @Column(name = "moderation_status", nullable = false, length = 20)
    private ReviewModerationStatus moderationStatus = ReviewModerationStatus.APPROVED;

    @Column(name = "seller_response", length = 2000)
    private String sellerResponse;

    @Column(name = "is_flagged", nullable = false)
    private boolean flagged;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "review", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("id ASC")
    private List<ReviewImage> images = new ArrayList<>();

    protected Review() {
    }

    public Review(
            UUID id,
            UUID buyerId,
            String buyerName,
            UUID storeId,
            UUID productId,
            String productName,
            UUID orderId,
            UUID orderItemProductId,
            int rating,
            String comment,
            boolean verifiedPurchase,
            ReviewModerationStatus moderationStatus,
            Instant now) {
        this.id = Objects.requireNonNull(id, "id");
        this.buyerId = Objects.requireNonNull(buyerId, "buyerId");
        this.buyerName = Objects.requireNonNull(buyerName, "buyerName");
        this.storeId = Objects.requireNonNull(storeId, "storeId");
        this.productId = Objects.requireNonNull(productId, "productId");
        this.productName = Objects.requireNonNull(productName, "productName");
        this.orderId = Objects.requireNonNull(orderId, "orderId");
        this.orderItemProductId = Objects.requireNonNull(orderItemProductId, "orderItemProductId");
        this.rating = rating;
        this.comment = Objects.requireNonNull(comment, "comment");
        this.verifiedPurchase = verifiedPurchase;
        this.moderationStatus = Objects.requireNonNull(moderationStatus, "moderationStatus");
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void addImage(ReviewImage image) {
        images.add(image);
    }

    public void reply(String response, Instant now) {
        this.sellerResponse = Objects.requireNonNull(response, "response");
        this.updatedAt = now;
    }

    public void flag(Instant now) {
        this.flagged = true;
        this.updatedAt = now;
    }

    public void moderate(ReviewModerationStatus status, Instant now) {
        this.moderationStatus = Objects.requireNonNull(status, "status");
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getLegacyId() {
        return legacyId;
    }

    public UUID getBuyerId() {
        return buyerId;
    }

    public String getBuyerName() {
        return buyerName;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getProductId() {
        return productId;
    }

    public String getProductName() {
        return productName;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public UUID getOrderItemProductId() {
        return orderItemProductId;
    }

    public int getRating() {
        return rating;
    }

    public String getComment() {
        return comment;
    }

    public boolean isVerifiedPurchase() {
        return verifiedPurchase;
    }

    public ReviewModerationStatus getModerationStatus() {
        return moderationStatus;
    }

    public String getSellerResponse() {
        return sellerResponse;
    }

    public boolean isFlagged() {
        return flagged;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public List<ReviewImage> getImages() {
        return List.copyOf(images);
    }
}
