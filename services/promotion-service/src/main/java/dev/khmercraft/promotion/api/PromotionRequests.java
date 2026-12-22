package dev.khmercraft.promotion.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.khmercraft.promotion.service.AdminSlideService.HouseSlideInput;
import dev.khmercraft.promotion.service.CampaignService.CampaignInput;
import dev.khmercraft.promotion.service.DiscountService.DiscountInput;
import dev.khmercraft.promotion.service.SlideService.ApplyInput;
import dev.khmercraft.promotion.service.SlideService.EditInput;
import java.math.BigDecimal;
import java.util.List;

/**
 * Request bodies of §20.9. The legacy schemas strip unknown keys rather than refuse them, so these
 * do too; validation lives in the services so both paths share it.
 */
public final class PromotionRequests {

    private PromotionRequests() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ApplyRequest(String storeId, String campaignId, String badge, String title, String subtitle,
            String imageUrl, String targetType, String targetId, String buttonText, String startDate, Integer days,
            @JsonProperty("isDraft") Boolean isDraft, String status) {

        ApplyInput toInput() {
            return new ApplyInput(storeId, campaignId, badge, title, subtitle, imageUrl, targetType, targetId, buttonText,
                    startDate, days, isDraft, status);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EditRequest(String title, String subtitle, String imageUrl, String targetType, String targetId,
            String startDate, Integer days, String status) {

        EditInput toInput() {
            return new EditInput(title, subtitle, imageUrl, targetType, targetId, startDate, days, status);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CampaignRequest(String title, String theme, String kicker, String description, String bannerImage,
            String startDate, String endDate, @JsonProperty("isFree") Boolean isFree, BigDecimal dailyRate, String status) {

        CampaignInput toInput() {
            return new CampaignInput(title, theme, kicker, description, bannerImage, startDate, endDate, isFree, dailyRate,
                    status);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReviewRequest(String status, String rejectionReason) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatusRequest(String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReorderRequest(String placement, List<String> ids) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record HouseSlideRequest(String placement, String badge, String title, String subtitle, String imageUrl,
            String targetUrl, String buttonText, String theme, String startDate, String endDate, Boolean publish) {

        HouseSlideInput toInput() {
            return new HouseSlideInput(placement, badge, title, subtitle, imageUrl, targetUrl, buttonText, theme, startDate,
                    endDate, publish);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DiscountRequest(String name, String code, String type, BigDecimal value, String appliesTo,
            List<String> productIds, String startDate, String endDate) {

        DiscountInput toInput() {
            return new DiscountInput(name, code, type, value, appliesTo, productIds, startDate, endDate);
        }
    }
}
