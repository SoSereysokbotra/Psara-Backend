package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.WishlistService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Wishlist (spec §9 row 24, §20.16): {@code /api/wishlist}, the gateway rewrite target
 * {@code /api/v1/wishlist}, and the documented read alias {@code /api/v1/users/me/wishlist}.
 * Add, remove and merge are idempotent and always scoped to the caller.
 */
@RestController
@Tag(name = "Wishlist", description = "The caller's wishlist (spec §9 row 24, §20.16). Every operation "
        + "is idempotent and scoped to the caller.")
@SecurityRequirement(name = "bearerAuth")
public class WishlistController {

    private final WishlistService wishlistService;

    public WishlistController(WishlistService wishlistService) {
        this.wishlistService = wishlistService;
    }

    @Operation(
            summary = "List the caller's wishlist",
            description = "200 {items:[{productId,addedAt}]}, newest first (Q-53: the §19.6 "
                    + "product summary arrives with catalog-service in P2).")
    @GetMapping({"/api/wishlist", "/api/v1/wishlist", "/api/v1/users/me/wishlist"})
    public ResponseEntity<WishlistResponse> list(CurrentUser caller) {
        List<WishlistItemResponse> items = wishlistService.list(caller).stream()
                .map(WishlistItemResponse::of)
                .toList();
        return ResponseEntity.ok(new WishlistResponse(items));
    }

    @Operation(
            summary = "Add a product to the wishlist",
            description = "201 {added:true}; adding an already-listed product is not an error "
                    + "(idempotent). Errors: 422 VALIDATION_ERROR.")
    @ApiResponse(responseCode = "201", description = "Created", useReturnTypeSchema = true)
    @PostMapping({"/api/wishlist", "/api/v1/wishlist"})
    public ResponseEntity<AddedResponse> add(
            CurrentUser caller, @Valid @RequestBody WishlistAddRequest request) {
        wishlistService.add(caller, request.productId());
        return ResponseEntity.status(HttpStatus.CREATED).body(new AddedResponse(true));
    }

    @Operation(
            summary = "Remove a product from the wishlist",
            description = "204 with no body, also when the product was not listed (idempotent). "
                    + "Errors: 422 VALIDATION_ERROR for a malformed product id.")
    @ApiResponse(responseCode = "204", description = "No content")
    @DeleteMapping({"/api/wishlist/{productId}", "/api/v1/wishlist/{productId}"})
    public ResponseEntity<Void> remove(CurrentUser caller, @PathVariable UUID productId) {
        wishlistService.remove(caller, productId);
        return ResponseEntity.noContent().build();
    }

    @Operation(
            summary = "Merge a local wishlist",
            description = "200 {merged:number} counting only newly created entries; the request "
                    + "is deduplicated and capped at 200 ids. Errors: 422 VALIDATION_ERROR.")
    @PostMapping({"/api/wishlist/merge", "/api/v1/wishlist/merge"})
    public ResponseEntity<MergedResponse> merge(
            CurrentUser caller, @Valid @RequestBody WishlistMergeRequest request) {
        int merged = wishlistService.merge(caller, request.productIds());
        return ResponseEntity.ok(new MergedResponse(merged));
    }

    /** {@code 200 {items:[...]}} (spec §20.16). */
    public record WishlistResponse(List<WishlistItemResponse> items) {
    }

    /** {@code 201 {added:true}} (spec §20.16). */
    public record AddedResponse(boolean added) {
    }

    /** {@code 200 {merged:number}} (spec §20.16). */
    public record MergedResponse(int merged) {
    }
}
