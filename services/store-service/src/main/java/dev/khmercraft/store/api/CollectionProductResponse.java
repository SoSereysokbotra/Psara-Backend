package dev.khmercraft.store.api;

import dev.khmercraft.store.service.CatalogClient.CatalogProduct;
import java.math.BigDecimal;
import java.util.UUID;

public record CollectionProductResponse(
        UUID id, String name, BigDecimal price, String imageUrl, String category, String description) {

    static CollectionProductResponse from(CatalogProduct product) {
        return new CollectionProductResponse(product.id(), product.name(), product.price(),
                StoreCollectionResponse.orEmpty(product.image()), product.category(), product.description());
    }
}
