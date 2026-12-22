package dev.khmercraft.promotion.api;

import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.promotion.api.PromotionRequests.CampaignRequest;
import dev.khmercraft.promotion.api.PromotionRequests.HouseSlideRequest;
import dev.khmercraft.promotion.api.PromotionRequests.ReorderRequest;
import dev.khmercraft.promotion.api.PromotionRequests.ReviewRequest;
import dev.khmercraft.promotion.api.PromotionRequests.StatusRequest;
import dev.khmercraft.promotion.api.PromotionViews.CampaignView;
import dev.khmercraft.promotion.api.PromotionViews.DeletedView;
import dev.khmercraft.promotion.api.PromotionViews.SlideView;
import dev.khmercraft.promotion.service.AdminSlideService;
import dev.khmercraft.promotion.service.CampaignService;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.security.RequireRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Admin campaigns and slides (§20.9). ADMIN only; every change is audited. */
@Tag(name = "Admin promotions")
@SecurityRequirement(name = "bearerAuth")
@RequireRole("ADMIN")
@RestController
public class AdminPromotionController {

    private static final String CAMPAIGNS = "/api/promotions/campaigns";
    private static final String CAMPAIGNS_V1 = "/api/v1/promotions/campaigns";
    private static final String SLIDES = "/api/promotions/admin/slides";
    private static final String SLIDES_V1 = "/api/v1/promotions/admin/slides";

    private final CampaignService campaigns;
    private final AdminSlideService slides;

    public AdminPromotionController(CampaignService campaigns, AdminSlideService slides) {
        this.campaigns = campaigns;
        this.slides = slides;
    }

    // ------------------------------------------------------------------ campaigns

    @Operation(summary = "Create a campaign", description = "A free campaign gets a daily rate of 0 (legacy); a paid one "
            + "defaults to 3. Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PostMapping(CAMPAIGNS)
    @ResponseStatus(HttpStatus.CREATED)
    public CampaignView<BigDecimal> createCampaign(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody CampaignRequest request) {
        return PromotionViews.LEGACY.campaign(campaigns.create(admin, request.toInput()));
    }

    @Operation(summary = "Create a campaign (v1 money)", description = "Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR, "
            + "503 UPSTREAM_UNAVAILABLE.")
    @PostMapping(CAMPAIGNS_V1)
    @ResponseStatus(HttpStatus.CREATED)
    public CampaignView<MoneyResponse> createCampaignV1(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody CampaignRequest request) {
        return PromotionViews.V1.campaign(campaigns.create(admin, request.toInput()));
    }

    @Operation(summary = "Edit a campaign", description = "Errors: 403 FORBIDDEN, 404 NOT_FOUND, 422 VALIDATION_ERROR.")
    @PatchMapping(CAMPAIGNS + "/{id}")
    public CampaignView<BigDecimal> updateCampaign(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID id, @RequestBody CampaignRequest request) {
        return PromotionViews.LEGACY.campaign(campaigns.update(admin, id, request.toInput()));
    }

    @Operation(summary = "Edit a campaign (v1 money)", description = "Errors: 403 FORBIDDEN, 404 NOT_FOUND, "
            + "422 VALIDATION_ERROR.")
    @PatchMapping(CAMPAIGNS_V1 + "/{id}")
    public CampaignView<MoneyResponse> updateCampaignV1(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID id, @RequestBody CampaignRequest request) {
        return PromotionViews.V1.campaign(campaigns.update(admin, id, request.toInput()));
    }

    // ------------------------------------------------------------------ slides

    @Operation(summary = "All slides", description = "Optional status (ALL for every status) and placement; no "
            + "pagination. Each slide carries isLive. Errors: 403 FORBIDDEN.")
    @GetMapping(SLIDES)
    public List<SlideView<BigDecimal>> list(
            @RequestParam(required = false) String status, @RequestParam(required = false) String placement) {
        return PromotionViews.LEGACY.adminSlides(slides.list(status, placement));
    }

    @Operation(summary = "All slides (v1 money)", description = "Errors: 403 FORBIDDEN.")
    @GetMapping(SLIDES_V1)
    public List<SlideView<MoneyResponse>> listV1(
            @RequestParam(required = false) String status, @RequestParam(required = false) String placement) {
        return PromotionViews.V1.adminSlides(slides.list(status, placement));
    }

    @Operation(summary = "Approve or reject a slide", description = "A rejection needs a reason; an approved slide goes "
            + "to the end of its carousel. Errors: 403 FORBIDDEN, 404 NOT_FOUND, 409 SLIDE_NOT_SUBMITTED, "
            + "422 VALIDATION_ERROR.")
    @PatchMapping(SLIDES + "/{id}/review")
    public SlideView<BigDecimal> review(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID id, @RequestBody ReviewRequest request) {
        return PromotionViews.LEGACY.slide(slides.review(admin, id, request.status(), request.rejectionReason()));
    }

    @Operation(summary = "Approve or reject a slide (v1 money)", description = "Errors: 403 FORBIDDEN, 404 NOT_FOUND, "
            + "409 SLIDE_NOT_SUBMITTED, 422 VALIDATION_ERROR.")
    @PatchMapping(SLIDES_V1 + "/{id}/review")
    public SlideView<MoneyResponse> reviewV1(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID id, @RequestBody ReviewRequest request) {
        return PromotionViews.V1.slide(slides.review(admin, id, request.status(), request.rejectionReason()));
    }

    @Operation(summary = "Reorder a carousel", description = "ids (1-100) is the whole new order of the placement, first "
            + "shown first; all or nothing. Answers the placement's slides as an array, like legacy. Errors: "
            + "403 FORBIDDEN, 422 VALIDATION_ERROR.")
    @PutMapping(SLIDES + "/reorder")
    public List<SlideView<BigDecimal>> reorder(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody ReorderRequest request) {
        return PromotionViews.LEGACY.adminSlides(slides.reorder(admin, request.placement(), request.ids()));
    }

    @Operation(summary = "Reorder a carousel (v1 money)", description = "Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR.")
    @PutMapping(SLIDES_V1 + "/reorder")
    public List<SlideView<MoneyResponse>> reorderV1(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody ReorderRequest request) {
        return PromotionViews.V1.adminSlides(slides.reorder(admin, request.placement(), request.ids()));
    }

    @Operation(summary = "Create a house slide", description = "A Psara slide with no store and no billing; targetUrl "
            + "must be a path on this site. Published at once unless publish is false. Errors: 403 FORBIDDEN, "
            + "422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PostMapping(SLIDES)
    @ResponseStatus(HttpStatus.CREATED)
    public SlideView<BigDecimal> createHouse(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody HouseSlideRequest request) {
        return PromotionViews.LEGACY.slide(slides.createHouse(admin, request.toInput()));
    }

    @Operation(summary = "Create a house slide (v1 money)", description = "Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR, "
            + "503 UPSTREAM_UNAVAILABLE.")
    @PostMapping(SLIDES_V1)
    @ResponseStatus(HttpStatus.CREATED)
    public SlideView<MoneyResponse> createHouseV1(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody HouseSlideRequest request) {
        return PromotionViews.V1.slide(slides.createHouse(admin, request.toInput()));
    }

    @Operation(summary = "Edit a slide", description = "Content on house slides only; placement and dates on any slide. "
            + "Errors: 403 FORBIDDEN, 404 NOT_FOUND, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PatchMapping(SLIDES + "/{id}")
    public SlideView<BigDecimal> update(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID id, @RequestBody HouseSlideRequest request) {
        return PromotionViews.LEGACY.slide(slides.update(admin, id, request.toInput()));
    }

    @Operation(summary = "Edit a slide (v1 money)", description = "Errors: 403 FORBIDDEN, 404 NOT_FOUND, "
            + "422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PatchMapping(SLIDES_V1 + "/{id}")
    public SlideView<MoneyResponse> updateV1(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID id, @RequestBody HouseSlideRequest request) {
        return PromotionViews.V1.slide(slides.update(admin, id, request.toInput()));
    }

    @Operation(summary = "Pause, resume or unpublish a slide", description = "status is APPROVED, PAUSED or DRAFT (house "
            + "slides only). Errors: 403 FORBIDDEN, 404 NOT_FOUND, 409 INVALID_SLIDE_TRANSITION, 422 VALIDATION_ERROR.")
    @PatchMapping(SLIDES + "/{id}/status")
    public SlideView<BigDecimal> setStatus(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID id, @RequestBody StatusRequest request) {
        return PromotionViews.LEGACY.slide(slides.setStatus(admin, id, request.status()));
    }

    @Operation(summary = "Pause, resume or unpublish a slide (v1 money)", description = "Errors: 403 FORBIDDEN, "
            + "404 NOT_FOUND, 409 INVALID_SLIDE_TRANSITION, 422 VALIDATION_ERROR.")
    @PatchMapping(SLIDES_V1 + "/{id}/status")
    public SlideView<MoneyResponse> setStatusV1(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID id, @RequestBody StatusRequest request) {
        return PromotionViews.V1.slide(slides.setStatus(admin, id, request.status()));
    }

    @Operation(summary = "Delete a slide", description = "Errors: 403 FORBIDDEN, 404 NOT_FOUND.")
    @DeleteMapping({SLIDES + "/{id}", SLIDES_V1 + "/{id}"})
    public DeletedView delete(@Parameter(hidden = true) CurrentUser admin, @PathVariable UUID id) {
        slides.delete(admin, id);
        return DeletedView.DONE;
    }
}
