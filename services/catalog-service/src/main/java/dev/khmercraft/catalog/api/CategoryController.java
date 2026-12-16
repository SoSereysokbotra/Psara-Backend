package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.service.CategoryTreeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Categories")
@SecurityRequirements
@RestController
public class CategoryController {

    private final CategoryTreeService categoryTree;

    public CategoryController(CategoryTreeService categoryTree) {
        this.categoryTree = categoryTree;
    }

    @Operation(
            summary = "Get the category tree",
            description = "Two levels, with the number of published products; empty categories are left out.")
    @GetMapping({"/api/categories", "/api/v1/categories"})
    public CategoryListResponse categories() {
        return CategoryListResponse.from(categoryTree.tree());
    }
}
