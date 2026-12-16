package dev.khmercraft.store.api;

import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.store.service.CatalogClient.CatalogProduct;
import java.util.UUID;

/** A product of a collection on {@code /api/v1}, with its price as a string amount. */
public record V1CollectionProductResponse(
        UUID id, String name, MoneyResponse price, String imageUrl, String category, String description) {

    static V1CollectionProductResponse from(CatalogProduct product) {
        return new V1CollectionProductResponse(product.id(), product.name(), MoneyResponse.usd(product.price()),
                StoreCollectionResponse.orEmpty(product.image()), product.category(), product.description());
    }
}
