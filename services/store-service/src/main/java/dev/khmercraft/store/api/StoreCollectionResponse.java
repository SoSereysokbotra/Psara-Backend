package dev.khmercraft.store.api;

import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.store.domain.StoreCollection;
import dev.khmercraft.store.service.CatalogClient.CatalogProduct;
import dev.khmercraft.store.service.StoreCollectionService.FilledCollection;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * A visible collection (§20.8). {@code productIds} and {@code productCount} describe the same products
 * as {@code products}, so a draft is not announced either. Missing text is an empty string, as in the
 * legacy API.
 *
 * @param <P> the product shape, which differs in how it writes money (C-9)
 */
public record StoreCollectionResponse<P>(
        UUID id,
        UUID storeId,
        String name,
        String slug,
        String description,
        String coverImage,
        List<UUID> productIds,
        List<P> products,
        int productCount,
        int sortOrder) {

    static <P> StoreCollectionResponse<P> from(FilledCollection filled, Function<CatalogProduct, P> shape) {
        StoreCollection collection = filled.collection();
        return new StoreCollectionResponse<>(
                collection.getId(),
                collection.getStoreId(),
                collection.getName(),
                collection.getSlug(),
                orEmpty(collection.getDescription()),
                orEmpty(MediaUrl.publicOrNull(collection.getCoverImage())),
                filled.products().stream().map(CatalogProduct::id).toList(),
                filled.products().stream().map(shape).toList(),
                filled.products().size(),
                collection.getSortOrder());
    }

    static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
