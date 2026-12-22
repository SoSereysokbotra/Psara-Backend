package dev.khmercraft.store.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A hand-picked group of products of one store. The products themselves belong to catalog-service. */
@Entity
@Table(name = "store_collections")
public class StoreCollection {

    @Id
    private UUID id;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 120)
    private String slug;

    @Column(length = 1000)
    private String description;

    @Column(name = "cover_image")
    private String coverImage;

    @Column(nullable = false)
    private boolean visible;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    /** Breaks a tie between equal positions: the newer collection comes first. */
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @ElementCollection
    @CollectionTable(name = "store_collection_products", joinColumns = @JoinColumn(name = "collection_id"))
    @OrderColumn(name = "sort_order")
    @Column(name = "product_id", nullable = false)
    private List<UUID> productIds = new ArrayList<>();

    protected StoreCollection() {
    }

    public StoreCollection(
            UUID id,
            UUID storeId,
            String name,
            String slug,
            String description,
            String coverImage,
            List<UUID> productIds,
            boolean visible,
            int sortOrder,
            Instant now) {
        this.id = id;
        this.storeId = storeId;
        this.name = name;
        this.slug = slug;
        this.description = description;
        this.coverImage = coverImage;
        this.productIds = productIds == null ? new ArrayList<>() : new ArrayList<>(productIds);
        this.visible = visible;
        this.sortOrder = sortOrder;
        this.createdAt = now;
    }

    public void update(
            String name,
            String description,
            String coverImage,
            List<UUID> productIds,
            boolean visible,
            int sortOrder) {
        this.name = name;
        this.description = description;
        this.coverImage = coverImage;
        if (productIds != null) {
            this.productIds = new ArrayList<>(productIds);
        }
        this.visible = visible;
        this.sortOrder = sortOrder;
    }

    public UUID getId() {
        return id;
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

    public String getDescription() {
        return description;
    }

    public String getCoverImage() {
        return coverImage;
    }

    public boolean isVisible() {
        return visible;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    /** In the order the seller chose. A gap in the stored positions is skipped. */
    public List<UUID> getProductIds() {
        return productIds.stream().filter(Objects::nonNull).toList();
    }
}
