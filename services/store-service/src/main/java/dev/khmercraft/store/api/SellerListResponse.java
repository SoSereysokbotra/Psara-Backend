package dev.khmercraft.store.api;

import dev.khmercraft.store.service.CatalogClient.CatalogSeller;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Sellers with at least one published product, best selling first (§20.2). {@code id} is the account id. */
public record SellerListResponse(List<SellerResponse> sellers, int total) {

    public record SellerResponse(
            UUID id, String slug, String name, String storeName, String location, long productCount,
            BigDecimal rating, long reviewCount, long soldCount, boolean hasAccount) {
    }

    static SellerListResponse from(List<CatalogSeller> sellers) {
        return new SellerListResponse(sellers.stream().map(SellerListResponse::seller).toList(), sellers.size());
    }

    /** {@code hasAccount} was false only for legacy products without an owner; a product always has one now. */
    private static SellerResponse seller(CatalogSeller seller) {
        return new SellerResponse(
                seller.sellerUserId(),
                seller.slug(),
                seller.sellerName(),
                seller.storeName() == null ? seller.sellerName() : seller.storeName(),
                seller.location() == null ? "" : seller.location(),
                seller.productCount(),
                seller.rating(),
                seller.reviewCount(),
                seller.soldCount(),
                true);
    }
}
