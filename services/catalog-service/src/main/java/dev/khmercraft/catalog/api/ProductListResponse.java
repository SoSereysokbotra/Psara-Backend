package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.service.ProductQuery;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;

/** The legacy list envelope of spec §19.6. An empty result still has one page, as in the legacy API. */
public record ProductListResponse(
        List<ProductResponse> products,
        long total,
        int page,
        int limit,
        int totalPages,
        AppliedFilters appliedFilters) {

    /** {@code priceMax} is the effective bound, after the {@code under-5} cap. */
    public record AppliedFilters(
            String search,
            String category,
            String subcategory,
            UUID storeId,
            String location,
            String collection,
            BigDecimal priceMin,
            BigDecimal priceMax,
            String sort,
            String status) {
    }

    public static ProductListResponse from(Page<Product> page, ProductQuery query) {
        return new ProductListResponse(
                page.getContent().stream().map(ProductResponse::from).toList(),
                page.getTotalElements(),
                query.page(),
                query.limit(),
                Math.max(1, page.getTotalPages()),
                new AppliedFilters(
                        query.search(), query.category(), query.subcategory(), query.storeId(), query.location(),
                        query.collection() == null ? null : query.collection().key(),
                        query.priceMin(), query.priceMax(), query.sort().key(), query.status().name()));
    }
}
