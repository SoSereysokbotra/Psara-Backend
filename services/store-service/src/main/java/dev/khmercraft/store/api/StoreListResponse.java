package dev.khmercraft.store.api;

import java.util.List;
import org.springframework.data.domain.Page;

/** The legacy directory envelope. An empty directory still has one page, as in the legacy API. */
public record StoreListResponse(List<PublicStoreResponse> stores, Pagination pagination) {

    public record Pagination(long total, int page, int limit, int totalPages) {
    }

    static StoreListResponse from(Page<PublicStoreResponse> stores, int page, int limit) {
        return new StoreListResponse(stores.getContent(),
                new Pagination(stores.getTotalElements(), page, limit, Math.max(1, stores.getTotalPages())));
    }
}
