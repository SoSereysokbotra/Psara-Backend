package dev.khmercraft.store.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.store.domain.StoreCollection;
import dev.khmercraft.store.service.StoreCollectionWriteService;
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

/** Store-scoped collection mutations (spec §20.8, P7-T13). */
@Tag(name = "Store collections")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class StoreCollectionWriteController {

    private final StoreCollectionWriteService writer;

    public StoreCollectionWriteController(StoreCollectionWriteService writer) {
        this.writer = writer;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateCollectionRequest(
            String name, String description, String coverImage, List<UUID> productIds, Boolean visible) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UpdateCollectionRequest(
            String name,
            String description,
            String coverImage,
            List<UUID> productIds,
            Boolean visible,
            Integer sortOrder) {
    }

    public record OwnerCollectionItem(
            UUID id,
            String name,
            String slug,
            String description,
            String coverImage,
            List<UUID> productIds,
            boolean visible,
            int sortOrder) {

        static OwnerCollectionItem from(StoreCollection collection) {
            return new OwnerCollectionItem(
                    collection.getId(),
                    collection.getName(),
                    collection.getSlug(),
                    collection.getDescription(),
                    collection.getCoverImage(),
                    collection.getProductIds(),
                    collection.isVisible(),
                    collection.getSortOrder());
        }
    }

    public record OwnerCollectionsResponse(List<OwnerCollectionItem> collections) {
    }

    public record DeleteResponse(boolean deleted) {
    }

    @Operation(summary = "List all collections of the caller's store")
    @GetMapping({"/api/store-collections/my-stores/{storeId}", "/api/v1/store-collections/my-stores/{storeId}"})
    public OwnerCollectionsResponse listOwned(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId) {
        return new OwnerCollectionsResponse(
                writer.listOwned(storeId, caller.id()).stream().map(OwnerCollectionItem::from).toList());
    }

    @Operation(summary = "Create a store collection")
    @PostMapping({"/api/store-collections/my-stores/{storeId}", "/api/v1/store-collections/my-stores/{storeId}"})
    @ResponseStatus(HttpStatus.CREATED)
    public OwnerCollectionItem create(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @RequestBody CreateCollectionRequest request) {
        return OwnerCollectionItem.from(writer.create(
                storeId,
                caller.id(),
                request.name(),
                request.description(),
                request.coverImage(),
                request.productIds(),
                request.visible()));
    }

    @Operation(summary = "Update a store collection")
    @PatchMapping({
        "/api/store-collections/my-stores/{storeId}/{collectionId}",
        "/api/v1/store-collections/my-stores/{storeId}/{collectionId}"
    })
    public OwnerCollectionItem update(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @PathVariable UUID collectionId,
            @RequestBody UpdateCollectionRequest request) {
        return OwnerCollectionItem.from(writer.update(
                storeId,
                collectionId,
                caller.id(),
                request.name(),
                request.description(),
                request.coverImage(),
                request.productIds(),
                request.visible(),
                request.sortOrder()));
    }

    @Operation(summary = "Delete a store collection")
    @DeleteMapping({
        "/api/store-collections/my-stores/{storeId}/{collectionId}",
        "/api/v1/store-collections/my-stores/{storeId}/{collectionId}"
    })
    public DeleteResponse delete(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @PathVariable UUID collectionId) {
        writer.delete(storeId, collectionId, caller.id());
        return new DeleteResponse(true);
    }
}
