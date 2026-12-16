package dev.khmercraft.store.api;

import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.store.api.StoreCategoryResponses.OwnerStoreCategories;
import dev.khmercraft.store.api.StoreCategoryResponses.PublicStoreCategories;
import dev.khmercraft.store.service.StoreCategoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Store categories")
@RestController
public class StoreCategoryController {

    private final StoreCategoryService categories;

    public StoreCategoryController(StoreCategoryService categories) {
        this.categories = categories;
    }

    @Operation(
            summary = "Get the visible category tree of a store",
            description = "By store id or slug. Errors: 404 STORE_NOT_FOUND.")
    @SecurityRequirements
    @GetMapping({"/api/store-categories/stores/{idOrSlug}", "/api/v1/store-categories/stores/{idOrSlug}"})
    public PublicStoreCategories visible(@PathVariable String idOrSlug) {
        return PublicStoreCategories.from(categories.visibleTree(idOrSlug));
    }

    @Operation(
            summary = "Get the full category tree of the caller's store",
            description = "With hidden entries. Errors: 401 INVALID_CREDENTIALS, 404 STORE_NOT_FOUND "
                    + "(unknown, or owned by someone else).")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping({"/api/store-categories/my-stores/{storeId}", "/api/v1/store-categories/my-stores/{storeId}"})
    public OwnerStoreCategories all(@PathVariable String storeId, @Parameter(hidden = true) CurrentUser caller) {
        return OwnerStoreCategories.from(categories.fullTree(storeId, caller.id()));
    }
}
