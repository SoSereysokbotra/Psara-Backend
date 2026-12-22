package dev.khmercraft.promotion.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A seasonal homepage campaign sellers apply to (§5.8). Its pricing terms are copied onto each slide. */
@Entity
@Table(name = "promotion_campaigns")
public class PromotionCampaign {

    @Id
    private UUID id;

    @Column(name = "legacy_id", length = 24)
    private String legacyId;

    @Column(nullable = false, length = 200)
    private String title;

    @Convert(converter = ThemeConverter.class)
    @Column(nullable = false, length = 40)
    private CampaignTheme theme;

    @Column(length = 80)
    private String kicker;

    @Column(nullable = false)
    private String description;

    @Column(name = "banner_image_url")
    private String bannerImageUrl;

    @Column(name = "start_date", nullable = false)
    private Instant startDate;

    @Column(name = "end_date", nullable = false)
    private Instant endDate;

    @Column(name = "is_free", nullable = false)
    private boolean free;

    @Column(name = "free_days", nullable = false)
    private int freeDays;

    @Column(name = "daily_rate", nullable = false, precision = 14, scale = 2)
    private BigDecimal dailyRate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CampaignStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PromotionCampaign() {
    }

    public PromotionCampaign(UUID id, String legacyId, String title, CampaignTheme theme, String kicker, String description,
            String bannerImageUrl, Instant startDate, Instant endDate, boolean free, int freeDays, BigDecimal dailyRate,
            CampaignStatus status, Instant now) {
        this.id = id;
        this.legacyId = legacyId;
        this.title = title;
        this.theme = theme;
        this.kicker = kicker;
        this.description = description;
        this.bannerImageUrl = bannerImageUrl;
        this.startDate = startDate;
        this.endDate = endDate;
        this.free = free;
        this.freeDays = freeDays;
        this.dailyRate = dailyRate;
        this.status = status;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Partial admin edit (§20.9): a null argument leaves the field unchanged. */
    public void edit(String newTitle, CampaignTheme newTheme, String newKicker, String newDescription,
            CampaignStatus newStatus, Boolean newFree, BigDecimal newDailyRate, Instant now) {
        if (newTitle != null) {
            title = newTitle;
        }
        if (newTheme != null) {
            theme = newTheme;
        }
        if (newKicker != null) {
            kicker = newKicker;
        }
        if (newDescription != null) {
            description = newDescription;
        }
        if (newStatus != null) {
            status = newStatus;
        }
        if (newFree != null) {
            free = newFree;
        }
        if (newDailyRate != null) {
            dailyRate = newDailyRate;
        }
        updatedAt = now;
    }

    /** Days a slide in this campaign gets for free: none unless the campaign is free (Q-92). */
    public int slideFreeDays() {
        return free ? freeDays : 0;
    }

    public UUID getId() {
        return id;
    }

    public String getLegacyId() {
        return legacyId;
    }

    public String getTitle() {
        return title;
    }

    public CampaignTheme getTheme() {
        return theme;
    }

    public String getKicker() {
        return kicker;
    }

    public String getDescription() {
        return description;
    }

    public String getBannerImageUrl() {
        return bannerImageUrl;
    }

    public Instant getStartDate() {
        return startDate;
    }

    public Instant getEndDate() {
        return endDate;
    }

    public boolean isFree() {
        return free;
    }

    public int getFreeDays() {
        return freeDays;
    }

    public BigDecimal getDailyRate() {
        return dailyRate;
    }

    public CampaignStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Converter
    static class ThemeConverter implements AttributeConverter<CampaignTheme, String> {

        @Override
        public String convertToDatabaseColumn(CampaignTheme theme) {
            return theme == null ? null : theme.value();
        }

        @Override
        public CampaignTheme convertToEntityAttribute(String value) {
            return value == null ? null : CampaignTheme.parse(value)
                    .orElseThrow(() -> new IllegalStateException("Unknown campaign theme " + value));
        }
    }
}
