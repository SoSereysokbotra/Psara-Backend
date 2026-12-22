package dev.khmercraft.store.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A seller's storefront. There is one per user. */
@Entity
@Table(name = "stores")
public class Store {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "store_name", nullable = false, length = 160)
    private String storeName;

    @Column(nullable = false, length = 180)
    private String slug;

    @Column(name = "store_description")
    private String description;

    @Column(name = "store_tagline", length = 160)
    private String tagline;

    @Column(length = 120)
    private String announcement;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private StoreTheme theme = StoreTheme.FOREST;

    @JdbcTypeCode(SqlTypes.JSON)
    private StoreAppearance appearance;

    @Column(name = "show_contact", nullable = false)
    private boolean showContact;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "featured_product_ids", nullable = false)
    private List<UUID> featuredProductIds = List.of();

    @Column(name = "avatar_url")
    private String avatarUrl;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "cover_urls", nullable = false)
    private List<String> coverUrls = List.of();

    @Enumerated(EnumType.STRING)
    @Column(name = "subscription_plan", nullable = false, length = 20)
    private SubscriptionPlan subscriptionPlan = SubscriptionPlan.STARTER;

    @Column(name = "plan_expires_at")
    private Instant planExpiresAt;

    @Column(name = "payment_method", length = 20)
    private String paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "onboarding_status", nullable = false, length = 20)
    private OnboardingStatus onboardingStatus = OnboardingStatus.COMPLETED;

    @Column(length = 160)
    private String location;

    @Column(name = "phone_number", length = 30)
    private String phoneNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_status", nullable = false, length = 20)
    private StoreVerificationStatus verificationStatus = StoreVerificationStatus.UNVERIFIED;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(length = 80)
    private String category;

    @Column(nullable = false, precision = 2, scale = 1)
    private BigDecimal rating = BigDecimal.ZERO;

    @Column(name = "review_count", nullable = false)
    private int reviewCount;

    /** Null until saved, so that saving a new store inserts it and never overwrites one with the same id. */
    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Store() {
    }

    /** A new store: open at once, on the free plan (AUTH-12, §20.7). */
    public Store(UUID id, UUID userId, String storeName, String slug, String category, String description,
            Instant now) {
        this.id = id;
        this.userId = userId;
        this.storeName = storeName;
        this.slug = slug;
        this.category = category;
        this.description = description;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void verify(Instant at) {
        verificationStatus = StoreVerificationStatus.VERIFIED;
        verifiedAt = at;
    }

    /**
     * A paid subscription period from payment-service ({@code subscription.paid.v1}, BUG-044). A period that ends no
     * later than the one already recorded is an old or repeated event and changes nothing.
     *
     * @return whether the store changed
     */
    public boolean applyPaidPlan(SubscriptionPlan plan, Instant periodEnd, Instant now) {
        if (plan == SubscriptionPlan.STARTER || periodEnd == null
                || (planExpiresAt != null && !periodEnd.isAfter(planExpiresAt))) {
            return false;
        }
        this.subscriptionPlan = plan;
        this.planExpiresAt = periodEnd;
        this.updatedAt = now;
        return true;
    }

    public void updateRating(BigDecimal rating, int reviewCount, Instant now) {
        this.rating = rating;
        this.reviewCount = reviewCount;
        this.updatedAt = now;
    }

    public void configureInitialDetails(
            StoreAppearance appearance,
            String location,
            String phoneNumber,
            String avatarUrl,
            List<String> coverUrls,
            String paymentMethod) {
        this.appearance = appearance;
        this.location = location;
        this.phoneNumber = phoneNumber;
        this.avatarUrl = avatarUrl;
        this.coverUrls = coverUrls == null ? List.of() : List.copyOf(coverUrls);
        this.paymentMethod = paymentMethod;
        this.subscriptionPlan = SubscriptionPlan.STARTER;
        this.onboardingStatus = OnboardingStatus.COMPLETED;
    }

    public void updateProfile(
            String storeName,
            String description,
            StoreAppearance appearance,
            String tagline,
            String announcement,
            StoreTheme theme,
            boolean showContact,
            List<UUID> featuredProductIds,
            String location,
            String phoneNumber,
            String category,
            String avatarUrl,
            List<String> coverUrls,
            Instant now) {
        this.storeName = storeName;
        this.description = description;
        this.appearance = appearance;
        this.tagline = tagline;
        this.announcement = announcement;
        this.theme = theme;
        this.showContact = showContact;
        this.featuredProductIds = featuredProductIds == null ? List.of() : List.copyOf(featuredProductIds);
        this.location = location;
        this.phoneNumber = phoneNumber;
        this.category = category;
        this.avatarUrl = avatarUrl;
        this.coverUrls = coverUrls == null ? List.of() : List.copyOf(coverUrls);
        this.updatedAt = now;
    }

    public List<String> getCoverUrls() {
        return List.copyOf(coverUrls);
    }

    public boolean isVerified() {
        return verificationStatus == StoreVerificationStatus.VERIFIED;
    }

    public boolean isOpen() {
        return onboardingStatus == OnboardingStatus.COMPLETED;
    }

    public boolean isOwnedBy(UUID user) {
        return userId.equals(user);
    }

    public boolean isOnPaidPlan(Instant now) {
        return EffectivePlan.of(subscriptionPlan, planExpiresAt, now) != SubscriptionPlan.STARTER;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getStoreName() {
        return storeName;
    }

    public String getSlug() {
        return slug;
    }

    public String getDescription() {
        return description;
    }

    public String getTagline() {
        return tagline;
    }

    public String getAnnouncement() {
        return announcement;
    }

    public StoreTheme getTheme() {
        return theme;
    }

    public StoreAppearance getAppearance() {
        return appearance;
    }

    public boolean isShowContact() {
        return showContact;
    }

    public List<UUID> getFeaturedProductIds() {
        return List.copyOf(featuredProductIds);
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public String getBannerUrl() {
        return coverUrls.isEmpty() ? null : coverUrls.getFirst();
    }

    public SubscriptionPlan getSubscriptionPlan() {
        return subscriptionPlan;
    }

    public Instant getPlanExpiresAt() {
        return planExpiresAt;
    }

    public OnboardingStatus getOnboardingStatus() {
        return onboardingStatus;
    }

    public String getLocation() {
        return location;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public StoreVerificationStatus getVerificationStatus() {
        return verificationStatus;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public String getCategory() {
        return category;
    }

    public BigDecimal getRating() {
        return rating;
    }

    public int getReviewCount() {
        return reviewCount;
    }
}
