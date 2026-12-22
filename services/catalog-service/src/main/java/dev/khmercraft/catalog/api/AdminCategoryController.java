package dev.khmercraft.catalog.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.catalog.domain.Category;
import dev.khmercraft.catalog.service.AdminCatalogService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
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

/** Admin category management endpoints (spec §20.16). */
@Tag(name = "Admin Categories")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class AdminCategoryController {

    private final AdminCatalogService admin;

    public AdminCategoryController(AdminCatalogService admin) {
        this.admin = admin;
    }

    public record AdminCategoryItem(
            UUID id,
            UUID parentId,
            String slug,
            String name,
            int sortOrder,
            boolean visible) {

        static AdminCategoryItem from(Category category) {
            return new AdminCategoryItem(
                    category.getId(),
                    category.getParentId(),
                    category.getSlug(),
                    category.getName(),
                    category.getSortOrder(),
                    category.isVisible());
        }
    }

    public record AdminCategoryListResponse(List<AdminCategoryItem> categories, int total) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateCategoryRequest(String name, String slug, UUID parentId, Integer sortOrder, Boolean visible) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UpdateCategoryRequest(String name, String slug, Integer sortOrder, Boolean visible) {
    }

    public record DeactivateResponse(boolean deactivated) {
    }

    @Operation(summary = "List all categories including hidden (admin)", operationId = "listAdminCategories")
    @GetMapping({"/api/admin/categories", "/api/v1/admin/categories"})
    public AdminCategoryListResponse listAdminCategories(@Parameter(hidden = true) CurrentUser caller) {
        List<AdminCategoryItem> items = admin.listCategories(caller).stream()
                .map(AdminCategoryItem::from)
                .toList();
        return new AdminCategoryListResponse(items, items.size());
    }

    @Operation(summary = "Create a category (admin)", operationId = "createAdminCategory")
    @PostMapping({"/api/admin/categories", "/api/v1/admin/categories"})
    @ResponseStatus(HttpStatus.CREATED)
    public AdminCategoryItem createAdminCategory(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestBody CreateCategoryRequest request) {
        Category created = admin.createCategory(
                caller,
                request.name(),
                request.slug(),
                request.parentId(),
                request.sortOrder(),
                request.visible());
        return AdminCategoryItem.from(created);
    }

    @Operation(summary = "Update a category (admin; slug is immutable)", operationId = "updateAdminCategory")
    @PatchMapping({"/api/admin/categories/{id}", "/api/v1/admin/categories/{id}"})
    public AdminCategoryItem updateAdminCategory(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID id,
            @RequestBody UpdateCategoryRequest request) {
        Category updated = admin.updateCategory(
                caller,
                id,
                request.name(),
                request.slug(),
                request.sortOrder(),
                request.visible());
        return AdminCategoryItem.from(updated);
    }

    @Operation(summary = "Deactivate a category and its subcategories (admin)", operationId = "deactivateAdminCategory")
    @DeleteMapping({"/api/admin/categories/{id}", "/api/v1/admin/categories/{id}"})
    public DeactivateResponse deactivateAdminCategory(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id) {
        admin.deactivateCategory(caller, id);
        return new DeactivateResponse(true);
    }
}
