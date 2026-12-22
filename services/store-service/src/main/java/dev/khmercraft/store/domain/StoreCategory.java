package dev.khmercraft.store.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A category of one storefront, apart from the marketplace categories that catalog-service owns. */
@Entity
@Table(name = "store_categories")
public class StoreCategory {

    @Id
    private UUID id;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(nullable = false, length = 100)
    private String slug;

    @Column(length = 500)
    private String description;

    @Column(name = "image_url")
    private String imageUrl;

    @Column(nullable = false)
    private boolean visible;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @OneToMany(fetch = FetchType.LAZY)
    @JoinColumn(name = "store_category_id", nullable = false, insertable = false, updatable = false)
    @OrderBy("sortOrder ASC, id ASC")
    private List<StoreSubcategory> subcategories = new ArrayList<>();

    protected StoreCategory() {
    }

    public StoreCategory(
            UUID id, UUID storeId, String name, String slug, String description, String imageUrl, int sortOrder) {
        this.id = id;
        this.storeId = storeId;
        this.name = name;
        this.slug = slug;
        this.description = description;
        this.imageUrl = imageUrl;
        this.visible = true;
        this.sortOrder = sortOrder;
    }

    public void update(String name, String description, String imageUrl, boolean visible, int sortOrder) {
        this.name = name;
        this.description = description;
        this.imageUrl = imageUrl;
        this.visible = visible;
        this.sortOrder = sortOrder;
    }

    public void setSortOrder(int sortOrder) {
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

    public String getImageUrl() {
        return imageUrl;
    }

    public boolean isVisible() {
        return visible;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public List<StoreSubcategory> getSubcategories() {
        return List.copyOf(subcategories);
    }
}
