package dev.khmercraft.store.api;

import dev.khmercraft.store.service.StoreCollectionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Store collections")
@SecurityRequirements
@RestController
public class StoreCollectionController {

    private static final String LIST_DESCRIPTION = "Published products only. "
            + "Errors: 404 STORE_NOT_FOUND, 503 UPSTREAM_UNAVAILABLE.";
    private static final String DETAIL_DESCRIPTION = "By id or slug, published products only. "
            + "Errors: 404 STORE_NOT_FOUND, 404 COLLECTION_NOT_FOUND (unknown, hidden, or from another store), "
            + "503 UPSTREAM_UNAVAILABLE.";

    private final StoreCollectionService collections;

    public StoreCollectionController(StoreCollectionService collections) {
        this.collections = collections;
    }

    public record StoreCollections(List<StoreCollectionResponse<CollectionProductResponse>> collections) {
    }

    public record V1StoreCollections(List<StoreCollectionResponse<V1CollectionProductResponse>> collections) {
    }

    @Operation(summary = "List the visible collections of a store", description = LIST_DESCRIPTION)
    @GetMapping("/api/store-collections/stores/{idOrSlug}")
    public StoreCollections list(@PathVariable String idOrSlug) {
        return new StoreCollections(collections.visible(idOrSlug).stream()
                .map(found -> StoreCollectionResponse.from(found, CollectionProductResponse::from)).toList());
    }

    @Operation(summary = "List the visible collections of a store", description = LIST_DESCRIPTION)
    @GetMapping("/api/v1/store-collections/stores/{idOrSlug}")
    public V1StoreCollections listV1(@PathVariable String idOrSlug) {
        return new V1StoreCollections(collections.visible(idOrSlug).stream()
                .map(found -> StoreCollectionResponse.from(found, V1CollectionProductResponse::from)).toList());
    }

    @Operation(summary = "Get a visible collection of a store", description = DETAIL_DESCRIPTION)
    @GetMapping("/api/store-collections/stores/{idOrSlug}/{collection}")
    public StoreCollectionResponse<CollectionProductResponse> detail(
            @PathVariable String idOrSlug, @PathVariable String collection) {
        return StoreCollectionResponse.from(
                collections.visible(idOrSlug, collection), CollectionProductResponse::from);
    }

    @Operation(summary = "Get a visible collection of a store", description = DETAIL_DESCRIPTION)
    @GetMapping("/api/v1/store-collections/stores/{idOrSlug}/{collection}")
    public StoreCollectionResponse<V1CollectionProductResponse> detailV1(
            @PathVariable String idOrSlug, @PathVariable String collection) {
        return StoreCollectionResponse.from(
                collections.visible(idOrSlug, collection), V1CollectionProductResponse::from);
    }
}
