package dev.khmercraft.promotion.api;

import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.promotion.api.PromotionRequests.ApplyRequest;
import dev.khmercraft.promotion.api.PromotionRequests.EditRequest;
import dev.khmercraft.promotion.api.PromotionViews.DeletedView;
import dev.khmercraft.promotion.api.PromotionViews.SlideView;
import dev.khmercraft.promotion.service.SlideService;
import dev.khmercraft.security.CurrentUser;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A seller's homepage slides (§20.9). Another seller's slide is 404 (A-7). */
@Tag(name = "Seller slides")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class SellerSlideController {

    private static final String LEGACY = "/api/promotions/slides";
    private static final String V1 = "/api/v1/promotions/slides";

    private final SlideService slides;

    public SellerSlideController(SlideService slides) {
        this.slides = slides;
    }

    @Operation(summary = "Apply for a slide", description = "Created PENDING_APPROVAL, or DRAFT with isDraft. Priced by "
            + "BR-46 from the campaign (or 7 free days at 3 a day). The store must be the caller's. Errors: "
            + "404 NOT_FOUND, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PostMapping(LEGACY + "/apply")
    @ResponseStatus(HttpStatus.CREATED)
    public SlideView<BigDecimal> apply(@Parameter(hidden = true) CurrentUser caller, @RequestBody ApplyRequest request) {
        return PromotionViews.LEGACY.slide(slides.apply(caller, request.toInput()));
    }

    @Operation(summary = "Apply for a slide (v1 money)", description = "Errors: 404 NOT_FOUND, 422 VALIDATION_ERROR, "
            + "503 UPSTREAM_UNAVAILABLE.")
    @PostMapping(V1 + "/apply")
    @ResponseStatus(HttpStatus.CREATED)
    public SlideView<MoneyResponse> applyV1(@Parameter(hidden = true) CurrentUser caller, @RequestBody ApplyRequest request) {
        return PromotionViews.V1.slide(slides.apply(caller, request.toInput()));
    }

    @Operation(summary = "My slides", description = "Newest first.")
    @GetMapping(LEGACY + "/my")
    public List<SlideView<BigDecimal>> mine(@Parameter(hidden = true) CurrentUser caller) {
        return PromotionViews.LEGACY.slides(slides.mine(caller));
    }

    @Operation(summary = "My slides (v1 money)", description = "Newest first.")
    @GetMapping(V1 + "/my")
    public List<SlideView<MoneyResponse>> mineV1(@Parameter(hidden = true) CurrentUser caller) {
        return PromotionViews.V1.slides(slides.mine(caller));
    }

    @Operation(summary = "Edit a slide", description = "Drafts and pending slides only (BR-48). A new length re-prices "
            + "the slide. Errors: 400 CANNOT_EDIT, 404 NOT_FOUND, 422 VALIDATION_ERROR.")
    @PatchMapping(LEGACY + "/{id}")
    public SlideView<BigDecimal> edit(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id, @RequestBody EditRequest request) {
        return PromotionViews.LEGACY.slide(slides.edit(caller, id, request.toInput()));
    }

    @Operation(summary = "Edit a slide (v1 money)", description = "Errors: 400 CANNOT_EDIT, 404 NOT_FOUND, "
            + "422 VALIDATION_ERROR.")
    @PatchMapping(V1 + "/{id}")
    public SlideView<MoneyResponse> editV1(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id, @RequestBody EditRequest request) {
        return PromotionViews.V1.slide(slides.edit(caller, id, request.toInput()));
    }

    @Operation(summary = "Submit a draft for review", description = "Errors: 400 MISSING_TITLE, 400 CANNOT_EDIT, "
            + "404 NOT_FOUND.")
    @PostMapping(LEGACY + "/{id}/submit")
    public SlideView<BigDecimal> submit(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id) {
        return PromotionViews.LEGACY.slide(slides.submit(caller, id));
    }

    @Operation(summary = "Submit a draft for review (v1 money)", description = "Errors: 400 MISSING_TITLE, "
            + "400 CANNOT_EDIT, 404 NOT_FOUND.")
    @PostMapping(V1 + "/{id}/submit")
    public SlideView<MoneyResponse> submitV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id) {
        return PromotionViews.V1.slide(slides.submit(caller, id));
    }

    @Operation(summary = "Delete a slide", description = "Errors: 404 NOT_FOUND.")
    @DeleteMapping({LEGACY + "/{id}", V1 + "/{id}"})
    public DeletedView delete(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id) {
        slides.delete(caller, id);
        return DeletedView.DONE;
    }

    @Operation(summary = "Pay for a slide", description = "Opens a PayWay charge for an approved slide and returns it "
            + "under payment; isPaid turns true when the payment settles (BR-47). A slide needing no payment comes back "
            + "unchanged. Errors: 400 ALREADY_PAID, 404 NOT_FOUND, 409 SLIDE_NOT_PAYABLE, 503 PAYMENT_UNAVAILABLE.")
    @PostMapping(LEGACY + "/{id}/pay")
    public SlideView<BigDecimal> pay(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id) {
        return PromotionViews.LEGACY.paid(slides.pay(caller, id));
    }

    @Operation(summary = "Pay for a slide (v1 money)", description = "Errors: 400 ALREADY_PAID, 404 NOT_FOUND, "
            + "409 SLIDE_NOT_PAYABLE, 503 PAYMENT_UNAVAILABLE.")
    @PostMapping(V1 + "/{id}/pay")
    public SlideView<MoneyResponse> payV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id) {
        return PromotionViews.V1.paid(slides.pay(caller, id));
    }
}
