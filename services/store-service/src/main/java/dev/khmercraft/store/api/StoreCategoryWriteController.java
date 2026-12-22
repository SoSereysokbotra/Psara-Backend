package dev.khmercraft.store.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.store.api.StoreCategoryResponses.OwnerStoreCategories;
import dev.khmercraft.store.api.StoreCategoryResponses.OwnerStoreCategoryResponse;
import dev.khmercraft.store.api.StoreCategoryResponses.StoreSubcategoryResponse;
import dev.khmercraft.store.service.StoreCategoryWriteService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Store-scoped category and subcategory mutations (spec §20.8, P7-T13). */
@Tag(name = "Store categories")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class StoreCategoryWriteController {

    private final StoreCategoryWriteService writer;

    public StoreCategoryWriteController(StoreCategoryWriteService writer) {
        this.writer = writer;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateCategoryRequest(String name, String description, String imageUrl) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UpdateCategoryRequest(
            String name, String description, String imageUrl, Boolean visible, Integer sortOrder) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReorderRequest(List<UUID> orderedIds) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateSubcategoryRequest(String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UpdateSubcategoryRequest(String name, Boolean visible, Integer sortOrder) {
    }

    public record DeleteResponse(boolean deleted) {
    }

    @Operation(summary = "Create a store category")
    @PostMapping({"/api/store-categories/my-stores/{storeId}", "/api/v1/store-categories/my-stores/{storeId}"})
    @ResponseStatus(HttpStatus.CREATED)
    public OwnerStoreCategoryResponse createCategory(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @RequestBody CreateCategoryRequest request) {
        return OwnerStoreCategoryResponse.from(writer.createCategory(
                storeId, caller.id(), request.name(), request.description(), request.imageUrl()));
    }

    @Operation(summary = "Reorder store categories")
    @PatchMapping({
        "/api/store-categories/my-stores/{storeId}/reorder",
        "/api/v1/store-categories/my-stores/{storeId}/reorder"
    })
    public OwnerStoreCategories reorderCategories(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @RequestBody ReorderRequest request) {
        return OwnerStoreCategories.from(writer.reorderCategories(storeId, caller.id(), request.orderedIds()));
    }

    @Operation(summary = "Update a store category")
    @PatchMapping({
        "/api/store-categories/my-stores/{storeId}/{categoryId}",
        "/api/v1/store-categories/my-stores/{storeId}/{categoryId}"
    })
    public OwnerStoreCategoryResponse updateCategory(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @PathVariable UUID categoryId,
            @RequestBody UpdateCategoryRequest request) {
        return OwnerStoreCategoryResponse.from(writer.updateCategory(
                storeId, categoryId, caller.id(),
                request.name(), request.description(), request.imageUrl(), request.visible(), request.sortOrder()));
    }

    @Operation(summary = "Delete a store category")
    @DeleteMapping({
        "/api/store-categories/my-stores/{storeId}/{categoryId}",
        "/api/v1/store-categories/my-stores/{storeId}/{categoryId}"
    })
    public DeleteResponse deleteCategory(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @PathVariable UUID categoryId) {
        writer.deleteCategory(storeId, categoryId, caller.id());
        return new DeleteResponse(true);
    }

    @Operation(summary = "Create a store subcategory")
    @PostMapping({
        "/api/store-categories/my-stores/{storeId}/{categoryId}/subcategories",
        "/api/v1/store-categories/my-stores/{storeId}/{categoryId}/subcategories"
    })
    @ResponseStatus(HttpStatus.CREATED)
    public StoreSubcategoryResponse createSubcategory(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @PathVariable UUID categoryId,
            @RequestBody CreateSubcategoryRequest request) {
        return StoreSubcategoryResponse.from(writer.createSubcategory(storeId, categoryId, caller.id(), request.name()));
    }

    @Operation(summary = "Reorder store subcategories")
    @PatchMapping({
        "/api/store-categories/my-stores/{storeId}/{categoryId}/subcategories/reorder",
        "/api/v1/store-categories/my-stores/{storeId}/{categoryId}/subcategories/reorder"
    })
    public OwnerStoreCategoryResponse reorderSubcategories(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @PathVariable UUID categoryId,
            @RequestBody ReorderRequest request) {
        return OwnerStoreCategoryResponse.from(
                writer.reorderSubcategories(storeId, categoryId, caller.id(), request.orderedIds()));
    }

    @Operation(summary = "Update a store subcategory")
    @PatchMapping({
        "/api/store-categories/my-stores/{storeId}/{categoryId}/subcategories/{subcategoryId}",
        "/api/v1/store-categories/my-stores/{storeId}/{categoryId}/subcategories/{subcategoryId}"
    })
    public StoreSubcategoryResponse updateSubcategory(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @PathVariable UUID categoryId,
            @PathVariable UUID subcategoryId,
            @RequestBody UpdateSubcategoryRequest request) {
        return StoreSubcategoryResponse.from(writer.updateSubcategory(
                storeId, categoryId, subcategoryId, caller.id(),
                request.name(), request.visible(), request.sortOrder()));
    }

    @Operation(summary = "Delete a store subcategory")
    @DeleteMapping({
        "/api/store-categories/my-stores/{storeId}/{categoryId}/subcategories/{subcategoryId}",
        "/api/v1/store-categories/my-stores/{storeId}/{categoryId}/subcategories/{subcategoryId}"
    })
    public DeleteResponse deleteSubcategory(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @PathVariable UUID categoryId,
            @PathVariable UUID subcategoryId) {
        writer.deleteSubcategory(storeId, categoryId, subcategoryId, caller.id());
        return new DeleteResponse(true);
    }
}
