package dev.khmercraft.promotion.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.promotion.client.PaymentClient.SlidePayment;
import dev.khmercraft.promotion.domain.CampaignStatus;
import dev.khmercraft.promotion.domain.Discount;
import dev.khmercraft.promotion.domain.DiscountScope;
import dev.khmercraft.promotion.domain.DiscountStatus;
import dev.khmercraft.promotion.domain.DiscountType;
import dev.khmercraft.promotion.domain.PromotionCampaign;
import dev.khmercraft.promotion.domain.PromotionSlide;
import dev.khmercraft.promotion.domain.SlidePlacement;
import dev.khmercraft.promotion.domain.SlideStatus;
import dev.khmercraft.promotion.domain.SlideTargetType;
import dev.khmercraft.promotion.service.AdminSlideService.AdminSlide;
import dev.khmercraft.promotion.service.SlideService.PayResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Response shapes of §20.9. Slides and campaigns keep the legacy field names, and like the legacy
 * documents leave out what is not set. Money is a plain number on legacy paths and
 * {@code {"amount":"9.00","currency":"USD"}} on {@code /api/v1} (C-9). No view carries base64 (A-15).
 */
public final class PromotionViews {

    public static final Mapper<BigDecimal> LEGACY = new Mapper<>(Function.identity());
    public static final Mapper<MoneyResponse> V1 = new Mapper<>(MoneyResponse::usd);

    private PromotionViews() {
    }

    /** A slide. {@code isLive} is set in the admin list only; {@code payment} only after {@code pay} opened a charge. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SlideView<M>(
            UUID id,
            @JsonProperty("isHouse") boolean isHouse,
            SlidePlacement placement,
            int sortOrder,
            UUID storeId,
            String storeName,
            String storeSlug,
            UUID sellerUserId,
            UUID campaignId,
            String campaignTitle,
            String theme,
            String badge,
            String title,
            String subtitle,
            String imageUrl,
            SlideTargetType targetType,
            String targetId,
            String targetUrl,
            String buttonText,
            @LegacyTimestamp Instant startDate,
            @LegacyTimestamp Instant endDate,
            int days,
            int freeDays,
            int billableDays,
            M dailyRate,
            M totalPrice,
            @JsonProperty("isPaid") boolean isPaid,
            @LegacyTimestamp Instant paidAt,
            SlideStatus status,
            String rejectionReason,
            @LegacyTimestamp Instant reviewedAt,
            @LegacyTimestamp Instant createdAt,
            @LegacyTimestamp Instant updatedAt,
            @JsonProperty("isLive") Boolean isLive,
            PaymentView<M> payment) {
    }

    /** The PayWay QR to scan; {@code isPaid} turns true once payment-service confirms the charge. */
    public record PaymentView<M>(
            UUID paymentId,
            String tranId,
            M amount,
            String currency,
            String qrString,
            String deeplink,
            String appStore,
            String playStore,
            @LegacyTimestamp Instant expiresAt) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CampaignView<M>(
            UUID id,
            String title,
            String theme,
            String kicker,
            String description,
            String bannerImage,
            @LegacyTimestamp Instant startDate,
            @LegacyTimestamp Instant endDate,
            @JsonProperty("isFree") boolean isFree,
            int freeDays,
            M dailyRate,
            CampaignStatus status,
            @LegacyTimestamp Instant createdAt,
            @LegacyTimestamp Instant updatedAt) {
    }

    /** A discount; {@code status} is computed when read (PROMO-10), and {@code value} is a percentage or an amount. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DiscountView(
            UUID id,
            UUID storeId,
            String name,
            String code,
            DiscountType type,
            BigDecimal value,
            DiscountScope appliesTo,
            List<UUID> productIds,
            @LegacyTimestamp Instant startDate,
            @LegacyTimestamp Instant endDate,
            DiscountStatus status,
            int usageCount,
            @LegacyTimestamp Instant createdAt,
            @LegacyTimestamp Instant updatedAt) {

        public static DiscountView of(Discount discount, Instant now) {
            return new DiscountView(discount.getId(), discount.getStoreId(), discount.getName(), discount.getCode(),
                    discount.getType(), discount.getValue(), discount.getAppliesTo(), discount.getProductIds(),
                    discount.getStartDate(), discount.getEndDate(), discount.statusAt(now), discount.getUsageCount(),
                    discount.getCreatedAt(), discount.getUpdatedAt());
        }
    }

    /** Slide deletes answer the legacy client's {@code success} and §20.9's {@code deleted} (Q-87). */
    public record DeletedView(boolean success, boolean deleted) {

        public static final DeletedView DONE = new DeletedView(true, true);
    }

    public record SuccessView(boolean success) {

        public static final SuccessView DONE = new SuccessView(true);
    }

    /** Builds the views of one money representation. */
    public static final class Mapper<M> {

        private final Function<BigDecimal, M> money;

        Mapper(Function<BigDecimal, M> money) {
            this.money = money;
        }

        public SlideView<M> slide(PromotionSlide slide) {
            return slide(slide, null, null);
        }

        public SlideView<M> adminSlide(AdminSlide admin) {
            return slide(admin.slide(), admin.isLive(), null);
        }

        public List<SlideView<M>> slides(List<PromotionSlide> slides) {
            return slides.stream().map(this::slide).toList();
        }

        public List<SlideView<M>> adminSlides(List<AdminSlide> slides) {
            return slides.stream().map(this::adminSlide).toList();
        }

        public SlideView<M> paid(PayResult result) {
            SlidePayment p = result.payment();
            PaymentView<M> payment = p == null ? null : new PaymentView<>(p.paymentId(), p.tranId(), money.apply(p.amount()),
                    p.currency(), p.qrString(), p.deeplink(), p.appStore(), p.playStore(), p.expiresAt());
            return slide(result.slide(), null, payment);
        }

        public CampaignView<M> campaign(PromotionCampaign c) {
            return new CampaignView<>(c.getId(), c.getTitle(), c.getTheme().value(), c.getKicker(), c.getDescription(),
                    c.getBannerImageUrl(), c.getStartDate(), c.getEndDate(), c.isFree(), c.getFreeDays(),
                    money.apply(c.getDailyRate()), c.getStatus(), c.getCreatedAt(), c.getUpdatedAt());
        }

        public List<CampaignView<M>> campaigns(List<PromotionCampaign> campaigns) {
            return campaigns.stream().map(this::campaign).toList();
        }

        private SlideView<M> slide(PromotionSlide s, Boolean isLive, PaymentView<M> payment) {
            return new SlideView<>(s.getId(), s.isHouse(), s.getPlacement(), s.getSortOrder(), s.getStoreId(),
                    s.getStoreName(), s.getStoreSlug(), s.getSellerUserId(), s.getCampaignId(), s.getCampaignTitle(),
                    s.getTheme(), s.getBadge(), s.getTitle(), s.getSubtitle(), s.getImageUrl(), s.getTargetType(),
                    s.getTargetId(), s.getTargetUrl(), s.getButtonText(), s.getStartDate(), s.getEndDate(), s.getDays(),
                    s.getFreeDays(), s.getBillableDays(), money.apply(s.getDailyRate()), money.apply(s.getTotalPrice()),
                    s.isPaid(), s.getPaidAt(), s.getStatus(), s.getRejectionReason(), s.getReviewedAt(), s.getCreatedAt(),
                    s.getUpdatedAt(), isLive, payment);
        }
    }
}
