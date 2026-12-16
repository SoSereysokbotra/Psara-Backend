package dev.khmercraft.store.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.store.domain.StoreCollection;
import dev.khmercraft.store.repo.StoreCollectionRepository;
import dev.khmercraft.store.service.CatalogClient.CatalogProduct;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * The visible collections of a storefront with their products. Not transactional on purpose: each
 * query is complete in itself, and no database connection is held while catalog-service answers.
 */
@Service
public class StoreCollectionService {

    private final StoreCollectionRepository collections;
    private final StoreLookup lookup;
    private final CatalogClient catalog;

    public StoreCollectionService(
            StoreCollectionRepository collections, StoreLookup lookup, CatalogClient catalog) {
        this.collections = collections;
        this.lookup = lookup;
        this.catalog = catalog;
    }

    /** {@code products} holds the published ones only, in the seller's order (CAT-9). */
    public record FilledCollection(StoreCollection collection, List<CatalogProduct> products) {
    }

    public List<FilledCollection> visible(String storeIdOrSlug) {
        return fill(collections.findVisible(lookup.open(storeIdOrSlug).getId()));
    }

    public FilledCollection visible(String storeIdOrSlug, String collectionIdOrSlug) {
        UUID storeId = lookup.open(storeIdOrSlug).getId();
        StoreCollection collection = StoreLookup.asUuid(collectionIdOrSlug)
                .flatMap(id -> collections.findByStoreIdAndIdAndVisibleTrue(storeId, id))
                .or(() -> collections.findByStoreIdAndSlugAndVisibleTrue(storeId, collectionIdOrSlug))
                .orElseThrow(() -> new PlatformException(
                        ErrorCode.COLLECTION_NOT_FOUND, "Collection not found"));
        return fill(List.of(collection)).getFirst();
    }

    private List<FilledCollection> fill(List<StoreCollection> found) {
        List<UUID> ids = found.stream().flatMap(collection -> collection.getProductIds().stream()).distinct().toList();
        Map<UUID, CatalogProduct> published = catalog.products(ids).stream()
                .filter(CatalogProduct::isPublished)
                .collect(Collectors.toMap(CatalogProduct::id, Function.identity()));
        return found.stream()
                .map(collection -> new FilledCollection(collection, collection.getProductIds().stream()
                        .map(published::get).filter(Objects::nonNull).toList()))
                .toList();
    }
}
