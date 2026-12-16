package dev.khmercraft.store.api;

import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.store.service.CatalogClient;
import dev.khmercraft.store.service.StoreService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Store reads of spec §20.7, and the seller directory of §20.2. */
@Tag(name = "Stores")
@RestController
public class StoreController {

    private static final String LIST_DESCRIPTION = "Every store that finished onboarding, newest first; isVerified "
            + "is a badge, not a filter. At most 60 a page. Errors: 422 VALIDATION_ERROR.";

    private final StoreService stores;
    private final CatalogClient catalog;
    private final Clock clock;

    public StoreController(StoreService stores, CatalogClient catalog, Clock clock) {
        this.stores = stores;
        this.catalog = catalog;
        this.clock = clock;
    }

    @Operation(
            summary = "List sellers with a published product",
            description = "Best selling first, with totals over their products. Errors: 503 UPSTREAM_UNAVAILABLE.")
    @SecurityRequirements
    @GetMapping({"/api/sellers", "/api/v1/sellers"})
    public SellerListResponse sellers() {
        return SellerListResponse.from(catalog.sellers());
    }

    @Operation(summary = "List stores", description = LIST_DESCRIPTION)
    @SecurityRequirements
    @GetMapping("/api/sellers/stores")
    public StoreListResponse list(
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int limit) {
        return StoreListResponse.from(directory(page, limit), page, limit);
    }

    @Operation(summary = "List stores", description = LIST_DESCRIPTION)
    @SecurityRequirements
    @GetMapping("/api/v1/sellers/stores")
    public PageResponse<PublicStoreResponse> listV1(
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int limit) {
        Page<PublicStoreResponse> found = directory(page, limit);
        return new PageResponse<>(found.getContent(), page, limit, found.getTotalElements());
    }

    @Operation(
            summary = "Get a store by id or slug",
            description = "The public profile, without products. Errors: 404 STORE_NOT_FOUND.")
    @SecurityRequirements
    @GetMapping({"/api/sellers/stores/{idOrSlug}", "/api/v1/sellers/stores/{idOrSlug}"})
    public PublicStoreResponse detail(@PathVariable String idOrSlug) {
        return PublicStoreResponse.from(stores.publicStore(idOrSlug), clock.instant());
    }

    @Operation(
            summary = "List the caller's stores",
            description = "An empty list for a user without a store. Errors: 401 INVALID_CREDENTIALS.")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping({"/api/sellers/my-stores", "/api/v1/sellers/my-stores"})
    public List<OwnerStoreResponse> mine(@Parameter(hidden = true) CurrentUser caller) {
        return stores.storesOf(caller.id()).stream().map(OwnerStoreResponse::from).toList();
    }

    @Operation(
            summary = "Get one of the caller's stores",
            description = "The private view. Errors: 401 INVALID_CREDENTIALS, 404 STORE_NOT_FOUND "
                    + "(unknown, or owned by someone else).")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping({"/api/sellers/my-stores/{storeId}", "/api/v1/sellers/my-stores/{storeId}"})
    public OwnerStoreResponse own(@PathVariable String storeId, @Parameter(hidden = true) CurrentUser caller) {
        return OwnerStoreResponse.from(stores.ownStore(storeId, caller.id()));
    }

    private Page<PublicStoreResponse> directory(int page, int limit) {
        Instant now = clock.instant();
        return stores.directory(page, limit).map(store -> PublicStoreResponse.from(store, now));
    }
}
