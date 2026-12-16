package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.service.CategoryTreeService;
import java.util.List;

/** The two-level category tree of spec §20.2. */
public record CategoryListResponse(List<CategoryResponse> categories, int total) {

    public record CategoryResponse(
            String name, String slug, long productCount, List<SubcategoryResponse> subcategories) {
    }

    public record SubcategoryResponse(String name, String slug, long productCount) {
    }

    public static CategoryListResponse from(List<CategoryTreeService.Node> tree) {
        List<CategoryResponse> categories = tree.stream()
                .map(root -> new CategoryResponse(root.name(), root.slug(), root.productCount(),
                        root.children().stream()
                                .map(child -> new SubcategoryResponse(child.name(), child.slug(), child.productCount()))
                                .toList()))
                .toList();
        return new CategoryListResponse(categories, categories.size());
    }
}
