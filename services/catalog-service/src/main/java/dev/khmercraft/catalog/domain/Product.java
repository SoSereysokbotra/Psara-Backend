package dev.khmercraft.catalog.domain;

import dev.khmercraft.common.domain.MediaUrl;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

@Entity
@Table(name = "products")
public class Product {

    @Id
    private UUID id;

    @Column(name = "legacy_id", length = 24)
    private String legacyId;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "seller_user_id", nullable = false)
    private UUID sellerUserId;

    @Column(name = "seller_name", nullable = false, length = 160)
    private String sellerName;

    @Column(name = "store_name", length = 160)
    private String storeName;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false, length = 220)
    private String slug;

    @Column(nullable = false, length = 4000)
    private String description = "";

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal price;

    @Column(name = "compare_at_price", precision = 14, scale = 2)
    private BigDecimal compareAtPrice;

    @Column(nullable = false, length = 120)
    private String category;

    @Column(length = 120)
    private String subcategory;

    @Column(name = "store_category_id")
    private UUID storeCategoryId;

    @Column(name = "store_subcategory_id")
    private UUID storeSubcategoryId;

    @Column(length = 160)
    private String location;

    @Column(name = "image_url")
    private String imageUrl;

    @Column(name = "thumbnail_url")
    private String thumbnailUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProductStatus status = ProductStatus.ACTIVE;

    @Column(nullable = false, precision = 2, scale = 1)
    private BigDecimal rating = BigDecimal.ZERO;

    @Column(name = "review_count", nullable = false)
    private int reviewCount;

    @Column(nullable = false)
    private int stock;

    @Column(name = "sold_count", nullable = false)
    private int soldCount;

    @Column(name = "warehouse_id")
    private UUID warehouseId;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "product", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("sortOrder ASC")
    private Set<ProductImage> images = new LinkedHashSet<>();

    @OneToMany(mappedBy = "product", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("sortOrder ASC")
    private Set<ProductVariant> variants = new LinkedHashSet<>();

    protected Product() {
    }

    public Product(UUID id, UUID storeId, UUID sellerUserId, String sellerName,
                   String storeName, String name, String slug, String description,
                   BigDecimal price, BigDecimal compareAtPrice, String category,
                   String subcategory, String location, String imageUrl, String thumbnailUrl,
                   ProductStatus status, int stock, int soldCount) {
        this.id = id;
        this.storeId = storeId;
        this.sellerUserId = sellerUserId;
        this.sellerName = sellerName;
        this.storeName = storeName;
        this.name = name;
        this.slug = slug;
        this.description = description;
        this.price = price;
        this.compareAtPrice = compareAtPrice;
        this.category = category;
        this.subcategory = subcategory;
        this.location = location;
        this.imageUrl = imageUrl;
        this.thumbnailUrl = thumbnailUrl;
        this.status = status;
        this.stock = stock;
        this.soldCount = soldCount;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = createdAt;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getLegacyId() {
        return legacyId;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getSellerUserId() {
        return sellerUserId;
    }

    public String getSellerName() {
        return sellerName;
    }

    public String getStoreName() {
        return storeName;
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

    public BigDecimal getPrice() {
        return price;
    }

    public BigDecimal getCompareAtPrice() {
        return compareAtPrice;
    }

    public String getCategory() {
        return category;
    }

    public String getSubcategory() {
        return subcategory;
    }

    public UUID getStoreCategoryId() {
        return storeCategoryId;
    }

    public UUID getStoreSubcategoryId() {
        return storeSubcategoryId;
    }

    public long getVersion() {
        return version;
    }

    public String getLocation() {
        return location;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public String getThumbnailUrl() {
        return thumbnailUrl;
    }

    public ProductStatus getStatus() {
        return status;
    }

    public BigDecimal getRating() {
        return rating;
    }

    public int getReviewCount() {
        return reviewCount;
    }

    public int getStock() {
        return stock;
    }

    public int getSoldCount() {
        return soldCount;
    }

    public void reserveStock(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        if (stock < quantity) {
            throw new IllegalStateException("Insufficient stock for product " + id);
        }
        this.stock -= quantity;
        this.soldCount += quantity;
    }

    public void releaseStock(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        this.stock += quantity;
        this.soldCount = Math.max(0, this.soldCount - quantity);
    }

    public void setStock(int stock) {
        if (stock < 0) {
            throw new IllegalArgumentException("stock must not be negative");
        }
        this.stock = stock;
    }

    public void setStatus(ProductStatus status) {
        this.status = Objects.requireNonNull(status, "status");
    }

    public void updateSellerNames(String sellerName, String storeName) {
        this.sellerName = Objects.requireNonNull(sellerName, "sellerName");
        this.storeName = storeName;
    }

    public void updateDetails(
            String name,
            String slug,
            String description,
            BigDecimal price,
            BigDecimal compareAtPrice,
            String category,
            String subcategory,
            UUID storeCategoryId,
            UUID storeSubcategoryId,
            String location,
            UUID warehouseId,
            ProductStatus status) {
        this.name = name;
        this.slug = slug;
        this.description = description;
        this.price = price;
        this.compareAtPrice = compareAtPrice;
        this.category = category;
        this.subcategory = subcategory;
        this.storeCategoryId = storeCategoryId;
        this.storeSubcategoryId = storeSubcategoryId;
        this.location = location;
        this.warehouseId = warehouseId;
        this.status = status;
    }

    public void replaceImages(List<ProductImage> newImages, String primaryUrl, String primaryThumbUrl) {
        this.images.clear();
        this.images.addAll(newImages);
        this.imageUrl = primaryUrl;
        this.thumbnailUrl = primaryThumbUrl;
    }

    public void replaceVariants(List<ProductVariant> newVariants) {
        this.variants.clear();
        this.variants.addAll(newVariants);
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** Whether a card has a photo to load, decided from the product row alone. */
    public boolean hasImage() {
        return MediaUrl.publicOrNull(imageUrl) != null || MediaUrl.publicOrNull(thumbnailUrl) != null;
    }

    /** The photo for a product card: the small copy first, then the full one, then the gallery. */
    public Optional<String> cardImage() {
        return Stream.concat(Stream.of(thumbnailUrl == null ? "" : thumbnailUrl), mainImageCandidates())
                .map(MediaUrl::publicOrNull)
                .filter(Objects::nonNull)
                .findFirst();
    }

    /** The full-size photo: the main one, else the first of the gallery. */
    public Optional<String> mainImage() {
        return mainImageCandidates().map(MediaUrl::publicOrNull).filter(Objects::nonNull).findFirst();
    }

    private Stream<String> mainImageCandidates() {
        return Stream.concat(Stream.of(imageUrl == null ? "" : imageUrl), getImages().stream().map(ProductImage::getUrl));
    }

    public List<ProductImage> getImages() {
        return images.stream()
                .sorted(java.util.Comparator.comparingInt(ProductImage::getSortOrder))
                .toList();
    }

    public List<ProductVariant> getVariants() {
        return variants.stream()
                .sorted(java.util.Comparator.comparingInt(ProductVariant::getSortOrder))
                .toList();
    }
}
