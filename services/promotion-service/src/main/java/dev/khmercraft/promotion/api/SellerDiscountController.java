package dev.khmercraft.promotion.api;

import dev.khmercraft.promotion.api.PromotionRequests.DiscountRequest;
import dev.khmercraft.promotion.api.PromotionViews.DiscountView;
import dev.khmercraft.promotion.api.PromotionViews.SuccessView;
import dev.khmercraft.promotion.domain.Discount;
import dev.khmercraft.promotion.service.DiscountService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A seller's store discount codes (§20.9). Management only: cart and checkout do not apply them in v1
 * (Q-08). A store or discount that is not the caller's is 404 (A-7).
 */
@Tag(name = "Seller discounts")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class SellerDiscountController {

    private static final String LEGACY = "/api/sellers/my-stores/{storeId}/promotions";
    private static final String V1 = "/api/v1/sellers/my-stores/{storeId}/promotions";

    private final DiscountService discounts;

    public SellerDiscountController(DiscountService discounts) {
        this.discounts = discounts;
    }

    @Operation(summary = "A store's discounts", description = "Newest first; status is computed now (EXPIRED, "
            + "SCHEDULED or ACTIVE). Errors: 404 STORE_NOT_FOUND, 503 UPSTREAM_UNAVAILABLE.")
    @GetMapping({LEGACY, V1})
    public List<DiscountView> list(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId) {
        List<Discount> found = discounts.list(caller, storeId);
        Instant now = discounts.now();
        return found.stream().map(discount -> DiscountView.of(discount, now)).toList();
    }

    @Operation(summary = "Create a discount", description = "Defaults: PERCENTAGE, value 10, ALL_PRODUCTS, ending 7 "
            + "days after the start. Codes are unique per store, ignoring case. Errors: 404 STORE_NOT_FOUND, "
            + "409 DISCOUNT_CODE_TAKEN, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PostMapping({LEGACY, V1})
    @ResponseStatus(HttpStatus.CREATED)
    public DiscountView create(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody DiscountRequest request) {
        return DiscountView.of(discounts.create(caller, storeId, request.toInput()), discounts.now());
    }

    @Operation(summary = "Delete a discount", description = "Errors: 404 STORE_NOT_FOUND, 404 NOT_FOUND, "
            + "503 UPSTREAM_UNAVAILABLE.")
    @DeleteMapping({LEGACY + "/{promotionId}", V1 + "/{promotionId}"})
    public SuccessView delete(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @PathVariable UUID promotionId) {
        discounts.delete(caller, storeId, promotionId);
        return SuccessView.DONE;
    }
}
