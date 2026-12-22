package dev.khmercraft.promotion.api;

import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.promotion.api.PromotionViews.CampaignView;
import dev.khmercraft.promotion.domain.SlidePlacement;
import dev.khmercraft.promotion.service.CampaignService;
import dev.khmercraft.promotion.service.SlideCatalog;
import dev.khmercraft.promotion.service.SlideCatalog.PublicSlide;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The public homepage reads of §20.9. Both answer a bare array. */
@Tag(name = "Homepage promotions")
@SecurityRequirements
@RestController
public class PublicPromotionController {

    private final SlideCatalog catalog;
    private final CampaignService campaigns;

    public PublicPromotionController(SlideCatalog catalog, CampaignService campaigns) {
        this.catalog = catalog;
        this.campaigns = campaigns;
    }

    @Operation(summary = "Live slides of one carousel", description = "placement is HERO or BRAND_ADS (default; any "
            + "other value reads BRAND_ADS, as legacy did). Live means approved, inside its dates, and a house slide or "
            + "one needing no payment, in admin order. HERO answers [] when nothing is live; BRAND_ADS falls back to "
            + "the curated default slides (BR-47, BR-49).")
    @GetMapping({"/api/promotions/active", "/api/v1/promotions/active"})
    public List<PublicSlide> active(@RequestParam(required = false) String placement) {
        return catalog.active("HERO".equals(placement) ? SlidePlacement.HERO : SlidePlacement.BRAND_ADS);
    }

    @Operation(summary = "Campaigns", description = "Newest first.")
    @GetMapping("/api/promotions/campaigns")
    public List<CampaignView<BigDecimal>> campaigns() {
        return PromotionViews.LEGACY.campaigns(campaigns.list());
    }

    @Operation(summary = "Campaigns (v1 money)", description = "Newest first.")
    @GetMapping("/api/v1/promotions/campaigns")
    public List<CampaignView<MoneyResponse>> campaignsV1() {
        return PromotionViews.V1.campaigns(campaigns.list());
    }
}
