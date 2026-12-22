package dev.khmercraft.promotion.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One homepage slide (§5.8). Two kinds share the table: a seller's slide (a store, priced by
 * {@link SlidePricer}, reviewed by an admin) and a house slide an admin publishes directly.
 * {@code isPaid} keeps the legacy meaning "no payment is required" (BR-47).
 */
@Entity
@Table(name = "promotion_slides")
public class PromotionSlide {

    private static final long DAY_SECONDS = 86_400L;

    @Id
    private UUID id;

    @Column(name = "legacy_id", length = 24)
    private String legacyId;

    @Column(name = "is_house", nullable = false)
    private boolean house;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SlidePlacement placement;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "store_id")
    private UUID storeId;

    @Column(name = "store_name", nullable = false, length = 160)
    private String storeName;

    @Column(name = "store_slug", length = 180)
    private String storeSlug;

    @Column(name = "seller_user_id")
    private UUID sellerUserId;

    @Column(name = "campaign_id")
    private UUID campaignId;

    @Column(name = "campaign_title", length = 200)
    private String campaignTitle;

    @Column(length = 40)
    private String theme;

    @Column(length = 40)
    private String badge;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(length = 300)
    private String subtitle;

    @Column(name = "image_url")
    private String imageUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, length = 20)
    private SlideTargetType targetType;

    @Column(name = "target_id", nullable = false, length = 120)
    private String targetId;

    @Column(name = "target_url", nullable = false)
    private String targetUrl;

    @Column(name = "button_text", length = 80)
    private String buttonText;

    @Column(name = "start_date", nullable = false)
    private Instant startDate;

    @Column(name = "end_date", nullable = false)
    private Instant endDate;

    @Column(nullable = false)
    private int days;

    @Column(name = "free_days", nullable = false)
    private int freeDays;

    @Column(name = "billable_days", nullable = false)
    private int billableDays;

    @Column(name = "daily_rate", nullable = false, precision = 14, scale = 2)
    private BigDecimal dailyRate;

    @Column(name = "total_price", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalPrice;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "is_paid", nullable = false)
    private boolean paid;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SlideStatus status;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PromotionSlide() {
    }

    /** The store a seller's slide advertises, snapshotted at creation (§2.5). */
    public record StoreRef(UUID storeId, String name, String slug, UUID sellerUserId) {
    }

    /** The campaign terms copied onto a seller's slide; {@code campaignId} is null for none. */
    public record Terms(UUID campaignId, String campaignTitle, String theme, int freeDays, BigDecimal dailyRate) {
    }

    /** The creative a seller or admin writes. */
    public record Creative(String badge, String title, String subtitle, String imageUrl, String buttonText) {
    }

    public static PromotionSlide sellerSlide(UUID id, StoreRef store, Terms terms, Creative creative,
            SlideTargetType targetType, String targetId, Instant startDate, int days, boolean draft, Instant now) {
        PromotionSlide slide = new PromotionSlide();
        slide.id = id;
        slide.house = false;
        slide.placement = SlidePlacement.BRAND_ADS;
        slide.storeId = store.storeId();
        slide.storeName = store.name();
        slide.storeSlug = store.slug();
        slide.sellerUserId = store.sellerUserId();
        slide.campaignId = terms.campaignId();
        slide.campaignTitle = terms.campaignTitle();
        slide.theme = terms.theme();
        slide.freeDays = terms.freeDays();
        slide.dailyRate = terms.dailyRate();
        slide.applyCreative(creative);
        slide.retarget(targetType, targetId);
        slide.startDate = startDate;
        slide.reschedule(days, now);
        slide.status = draft ? SlideStatus.DRAFT : SlideStatus.PENDING_APPROVAL;
        slide.createdAt = now;
        slide.updatedAt = now;
        return slide;
    }

    /** A house slide: no store, no billing, approved at once unless kept as a draft. */
    public static PromotionSlide houseSlide(UUID id, SlidePlacement placement, int sortOrder, String theme, Creative creative,
            String targetUrl, Instant startDate, Instant endDate, boolean publish, String brand, Instant now) {
        PromotionSlide slide = new PromotionSlide();
        slide.id = id;
        slide.house = true;
        slide.placement = placement;
        slide.sortOrder = sortOrder;
        slide.storeName = brand;
        slide.theme = theme;
        slide.applyCreative(creative);
        slide.targetType = SlideTargetType.STORE;
        slide.targetId = brand.toLowerCase(java.util.Locale.ROOT);
        slide.targetUrl = targetUrl;
        slide.startDate = startDate;
        slide.endDate = endDate;
        slide.days = houseDays(startDate, endDate);
        slide.freeDays = slide.days;
        slide.billableDays = 0;
        slide.dailyRate = BigDecimal.ZERO.setScale(2);
        slide.totalPrice = BigDecimal.ZERO.setScale(2);
        slide.paid = true;
        slide.paidAt = now;
        slide.status = publish ? SlideStatus.APPROVED : SlideStatus.DRAFT;
        slide.reviewedAt = now;
        slide.createdAt = now;
        slide.updatedAt = now;
        return slide;
    }

    /** Restores a migrated slide exactly as the legacy database held it. */
    public static PromotionSlide migrated(UUID id, String legacyId, boolean house, SlidePlacement placement, int sortOrder,
            StoreRef store, Terms terms, Creative creative, SlideTargetType targetType, String targetId, String targetUrl,
            Instant startDate, Instant endDate, int days, int billableDays, BigDecimal totalPrice, boolean paid,
            Instant paidAt, SlideStatus status, String rejectionReason, Instant reviewedAt, Instant createdAt,
            Instant updatedAt) {
        PromotionSlide slide = new PromotionSlide();
        slide.id = id;
        slide.legacyId = legacyId;
        slide.house = house;
        slide.placement = placement;
        slide.sortOrder = sortOrder;
        slide.storeId = store.storeId();
        slide.storeName = store.name();
        slide.storeSlug = store.slug();
        slide.sellerUserId = store.sellerUserId();
        slide.campaignId = terms.campaignId();
        slide.campaignTitle = terms.campaignTitle();
        slide.theme = terms.theme();
        slide.freeDays = terms.freeDays();
        slide.dailyRate = terms.dailyRate();
        slide.applyCreative(creative);
        slide.targetType = targetType;
        slide.targetId = targetId;
        slide.targetUrl = targetUrl;
        slide.startDate = startDate;
        slide.endDate = endDate;
        slide.days = days;
        slide.billableDays = billableDays;
        slide.totalPrice = totalPrice;
        slide.paid = paid;
        slide.paidAt = paidAt;
        slide.status = status;
        slide.rejectionReason = rejectionReason;
        slide.reviewedAt = reviewedAt;
        slide.createdAt = createdAt;
        slide.updatedAt = updatedAt;
        return slide;
    }

    private static int houseDays(Instant start, Instant end) {
        long seconds = end.getEpochSecond() - start.getEpochSecond();
        return (int) Math.max(1, (seconds + DAY_SECONDS - 1) / DAY_SECONDS);
    }

    private void applyCreative(Creative creative) {
        badge = creative.badge();
        title = creative.title();
        subtitle = creative.subtitle();
        imageUrl = creative.imageUrl();
        buttonText = creative.buttonText();
    }

    // ------------------------------------------------------------------ seller edits

    public void editTitle(String value) {
        title = value;
    }

    public void editSubtitle(String value) {
        subtitle = value;
    }

    public void editImageUrl(String value) {
        imageUrl = value;
    }

    /** The target URL is derived, never taken from the seller: a store page or a product page. */
    public void retarget(SlideTargetType type, String id) {
        targetType = type;
        targetId = id;
        targetUrl = type == SlideTargetType.PRODUCT
                ? "/product/" + id
                : "/stores/" + (storeSlug == null || storeSlug.isBlank() ? String.valueOf(storeId) : storeSlug);
    }

    public void moveStart(Instant value, Instant now) {
        startDate = value;
        reschedule(days, now);
    }

    /** New length: the end date and the BR-46 price follow; a slide that becomes free is "paid" (BR-47). */
    public void reschedule(int newDays, Instant now) {
        days = newDays;
        endDate = startDate.plusSeconds(newDays * DAY_SECONDS);
        SlidePricer.Quote quote = SlidePricer.quote(true, newDays, freeDays, dailyRate);
        billableDays = quote.billableDays();
        totalPrice = quote.totalPrice();
        paid = !quote.requiresPayment();
        if (paid && paidAt == null) {
            paidAt = now;
        }
    }

    public void moveTo(SlideStatus value, Instant now) {
        status = value;
        updatedAt = now;
    }

    public void touch(Instant now) {
        updatedAt = now;
    }

    // ------------------------------------------------------------------ admin

    public void review(SlideStatus decision, String reason, UUID admin, Instant now) {
        status = decision;
        rejectionReason = decision == SlideStatus.REJECTED ? reason : null;
        reviewedAt = now;
        reviewedBy = admin;
        updatedAt = now;
    }

    /** Content edits apply to house slides only: a seller's creative is theirs (legacy adminUpdateSlide). */
    public void editHouseContent(Creative creative, String newTheme, String newTargetUrl) {
        if (creative.title() != null) {
            title = creative.title();
        }
        if (creative.subtitle() != null) {
            subtitle = creative.subtitle();
        }
        if (creative.badge() != null) {
            badge = creative.badge();
        }
        if (creative.imageUrl() != null) {
            imageUrl = creative.imageUrl();
        }
        if (creative.buttonText() != null) {
            buttonText = creative.buttonText();
        }
        if (newTheme != null) {
            theme = newTheme;
        }
        if (newTargetUrl != null) {
            targetUrl = newTargetUrl;
        }
    }

    public void place(SlidePlacement newPlacement, int newSortOrder) {
        placement = newPlacement;
        sortOrder = newSortOrder;
    }

    public void setWindow(Instant newStart, Instant newEnd) {
        startDate = newStart;
        endDate = newEnd;
    }

    // ------------------------------------------------------------------ payment

    public void paymentStarted(UUID newPaymentId, Instant now) {
        paymentId = newPaymentId;
        updatedAt = now;
    }

    /** Set from {@code payment.succeeded.v1} (or the non-production legacy shortcut, Q-09). */
    public void markPaid(UUID settledPaymentId, Instant paidAtValue, Instant now) {
        if (settledPaymentId != null) {
            paymentId = settledPaymentId;
        }
        paid = true;
        paidAt = paidAtValue;
        updatedAt = now;
    }

    public boolean isLive(Instant now) {
        return SlideRules.isLive(status, startDate, endDate, house, paid, totalPrice, now);
    }

    public boolean ownedBy(UUID userId) {
        return sellerUserId != null && sellerUserId.equals(userId);
    }

    public UUID getId() {
        return id;
    }

    public String getLegacyId() {
        return legacyId;
    }

    public boolean isHouse() {
        return house;
    }

    public SlidePlacement getPlacement() {
        return placement;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getStoreName() {
        return storeName;
    }

    public String getStoreSlug() {
        return storeSlug;
    }

    public UUID getSellerUserId() {
        return sellerUserId;
    }

    public UUID getCampaignId() {
        return campaignId;
    }

    public String getCampaignTitle() {
        return campaignTitle;
    }

    public String getTheme() {
        return theme;
    }

    public String getBadge() {
        return badge;
    }

    public String getTitle() {
        return title;
    }

    public String getSubtitle() {
        return subtitle;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public SlideTargetType getTargetType() {
        return targetType;
    }

    public String getTargetId() {
        return targetId;
    }

    public String getTargetUrl() {
        return targetUrl;
    }

    public String getButtonText() {
        return buttonText;
    }

    public Instant getStartDate() {
        return startDate;
    }

    public Instant getEndDate() {
        return endDate;
    }

    public int getDays() {
        return days;
    }

    public int getFreeDays() {
        return freeDays;
    }

    public int getBillableDays() {
        return billableDays;
    }

    public BigDecimal getDailyRate() {
        return dailyRate;
    }

    public BigDecimal getTotalPrice() {
        return totalPrice;
    }

    public UUID getPaymentId() {
        return paymentId;
    }

    public boolean isPaid() {
        return paid;
    }

    public Instant getPaidAt() {
        return paidAt;
    }

    public SlideStatus getStatus() {
        return status;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }

    public UUID getReviewedBy() {
        return reviewedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
