package dev.khmercraft.payout.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A store's name and owner as store-service last reported them (admin views read local tables, §2.5). */
@Entity
@Table(name = "payout_stores")
public class PayoutStore {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(length = 160)
    private String slug;

    @Column(name = "owner_user_id", nullable = false)
    private UUID ownerUserId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PayoutStore() {
    }

    public PayoutStore(UUID storeId, String name, String slug, UUID ownerUserId, Instant now) {
        this.storeId = storeId;
        refresh(name, slug, ownerUserId, now);
    }

    public final void refresh(String name, String slug, UUID ownerUserId, Instant now) {
        this.name = name;
        this.slug = slug;
        this.ownerUserId = ownerUserId;
        this.updatedAt = now;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getName() {
        return name;
    }

    public String getSlug() {
        return slug;
    }

    public UUID getOwnerUserId() {
        return ownerUserId;
    }
}
