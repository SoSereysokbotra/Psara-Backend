package dev.khmercraft.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One saved product for a user (spec §9 row 24, §20.16, §6.2 {@code wishlist_items}).
 *
 * <p>The table is identity-owned even though {@code product_id} points at catalog-service data;
 * there is no cross-schema foreign key (A-5). The unique key {@code (user_id, product_id)} is what
 * makes add and merge idempotent (Q-13).
 */
@Entity
@Table(name = "wishlist_items")
public class WishlistItem {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "product_id", nullable = false)
    private UUID productId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected WishlistItem() {
        // for JPA
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getProductId() {
        return productId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
