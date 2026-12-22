package dev.khmercraft.store.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "store_subcategories")
public class StoreSubcategory {

    @Id
    private UUID id;

    @Column(name = "store_category_id", nullable = false)
    private UUID storeCategoryId;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(nullable = false, length = 100)
    private String slug;

    @Column(nullable = false)
    private boolean visible;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected StoreSubcategory() {
    }

    public StoreSubcategory(UUID id, UUID storeCategoryId, String name, String slug, int sortOrder) {
        this.id = id;
        this.storeCategoryId = storeCategoryId;
        this.name = name;
        this.slug = slug;
        this.visible = true;
        this.sortOrder = sortOrder;
    }

    public void update(String name, boolean visible, int sortOrder) {
        this.name = name;
        this.visible = visible;
        this.sortOrder = sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    public UUID getStoreCategoryId() {
        return storeCategoryId;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getSlug() {
        return slug;
    }

    public boolean isVisible() {
        return visible;
    }

    public int getSortOrder() {
        return sortOrder;
    }
}
