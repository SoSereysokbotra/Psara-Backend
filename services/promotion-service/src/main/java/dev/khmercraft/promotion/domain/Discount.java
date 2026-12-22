package dev.khmercraft.promotion.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A seller's store discount code (§21.8). Managed only: cart and checkout do not redeem it in v1
 * (Q-08), so {@code usageCount} never moves.
 */
@Entity
@Table(name = "discounts")
public class Discount {

    @Id
    private UUID id;

    @Column(name = "legacy_id", length = 24)
    private String legacyId;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "seller_user_id", nullable = false)
    private UUID sellerUserId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 40)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private DiscountType type;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal value;

    @Enumerated(EnumType.STRING)
    @Column(name = "applies_to", nullable = false, length = 20)
    private DiscountScope appliesTo;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "product_ids", nullable = false, columnDefinition = "uuid[]")
    private UUID[] productIds;

    @Column(name = "start_date", nullable = false)
    private Instant startDate;

    @Column(name = "end_date", nullable = false)
    private Instant endDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private DiscountStatus status;

    @Column(name = "usage_count", nullable = false)
    private int usageCount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Discount() {
    }

    public Discount(UUID id, String legacyId, UUID storeId, UUID sellerUserId, String name, String code, DiscountType type,
            BigDecimal value, DiscountScope appliesTo, List<UUID> productIds, Instant startDate, Instant endDate,
            DiscountStatus status, int usageCount, Instant createdAt, Instant updatedAt) {
        this.id = id;
        this.legacyId = legacyId;
        this.storeId = storeId;
        this.sellerUserId = sellerUserId;
        this.name = name;
        this.code = code;
        this.type = type;
        this.value = value;
        this.appliesTo = appliesTo;
        this.productIds = productIds.toArray(UUID[]::new);
        this.startDate = startDate;
        this.endDate = endDate;
        this.status = status;
        this.usageCount = usageCount;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    /** The status a seller sees: computed from the dates, the stored value is ignored (§20.9, PROMO-10). */
    public DiscountStatus statusAt(Instant now) {
        return DiscountStatus.at(startDate, endDate, now);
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

    public String getName() {
        return name;
    }

    public String getCode() {
        return code;
    }

    public DiscountType getType() {
        return type;
    }

    public BigDecimal getValue() {
        return value;
    }

    public DiscountScope getAppliesTo() {
        return appliesTo;
    }

    public List<UUID> getProductIds() {
        return productIds == null ? List.of() : List.of(productIds);
    }

    public Instant getStartDate() {
        return startDate;
    }

    public Instant getEndDate() {
        return endDate;
    }

    public DiscountStatus getStoredStatus() {
        return status;
    }

    public int getUsageCount() {
        return usageCount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
