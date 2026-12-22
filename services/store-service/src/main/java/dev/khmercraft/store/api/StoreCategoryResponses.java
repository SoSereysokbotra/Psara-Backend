package dev.khmercraft.store.api;

import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.store.domain.StoreCategory;
import dev.khmercraft.store.domain.StoreSubcategory;
import java.util.List;
import java.util.UUID;

/** The category tree of a storefront, for shoppers and for the owner (§20.8). */
public final class StoreCategoryResponses {

    private StoreCategoryResponses() {
    }

    public record StoreSubcategoryResponse(UUID id, String name, String slug, boolean visible, int sortOrder) {

        static StoreSubcategoryResponse from(StoreSubcategory subcategory) {
            return new StoreSubcategoryResponse(subcategory.getId(), subcategory.getName(), subcategory.getSlug(),
                    subcategory.isVisible(), subcategory.getSortOrder());
        }
    }

    public record PublicStoreCategoryResponse(
            UUID id, String name, String slug, String description, String imageUrl,
            List<StoreSubcategoryResponse> subcategories) {
    }

    public record OwnerStoreCategoryResponse(
            UUID id, UUID storeId, String name, String slug, String description, String imageUrl, boolean visible,
            int sortOrder, List<StoreSubcategoryResponse> subcategories) {

        static OwnerStoreCategoryResponse from(StoreCategory category) {
            return new OwnerStoreCategoryResponse(category.getId(), category.getStoreId(),
                    category.getName(), category.getSlug(), category.getDescription(),
                    MediaUrl.publicOrNull(category.getImageUrl()), category.isVisible(),
                    category.getSortOrder(),
                    category.getSubcategories().stream().map(StoreSubcategoryResponse::from).toList());
        }
    }

    public record PublicStoreCategories(List<PublicStoreCategoryResponse> categories) {

        static PublicStoreCategories from(List<StoreCategory> categories) {
            return new PublicStoreCategories(categories.stream()
                    .map(category -> new PublicStoreCategoryResponse(category.getId(), category.getName(),
                            category.getSlug(), category.getDescription(),
                            MediaUrl.publicOrNull(category.getImageUrl()),
                            category.getSubcategories().stream().filter(StoreSubcategory::isVisible)
                                    .map(StoreSubcategoryResponse::from).toList()))
                    .toList());
        }
    }

    public record OwnerStoreCategories(List<OwnerStoreCategoryResponse> categories) {

        static OwnerStoreCategories from(List<StoreCategory> categories) {
            return new OwnerStoreCategories(categories.stream()
                    .map(category -> new OwnerStoreCategoryResponse(category.getId(), category.getStoreId(),
                            category.getName(), category.getSlug(), category.getDescription(),
                            MediaUrl.publicOrNull(category.getImageUrl()), category.isVisible(),
                            category.getSortOrder(),
                            category.getSubcategories().stream().map(StoreSubcategoryResponse::from).toList()))
                    .toList());
        }
    }
}
