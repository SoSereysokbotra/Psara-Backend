package dev.khmercraft.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "categories")
public class Category {

    @Id
    private UUID id;

    @Column(name = "parent_id")
    private UUID parentId;

    @Column(nullable = false, length = 120)
    private String slug;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean visible;

    protected Category() {
    }

    public Category(UUID id, UUID parentId, String slug, String name, int sortOrder, boolean visible) {
        this.id = id;
        this.parentId = parentId;
        this.slug = slug;
        this.name = name;
        this.sortOrder = sortOrder;
        this.visible = visible;
    }

    public UUID getId() {
        return id;
    }

    public UUID getParentId() {
        return parentId;
    }

    public String getSlug() {
        return slug;
    }

    public String getName() {
        return name;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public boolean isVisible() {
        return visible;
    }

    public void update(String name, int sortOrder, boolean visible) {
        this.name = name;
        this.sortOrder = sortOrder;
        this.visible = visible;
    }

    public void deactivate() {
        this.visible = false;
    }
}
