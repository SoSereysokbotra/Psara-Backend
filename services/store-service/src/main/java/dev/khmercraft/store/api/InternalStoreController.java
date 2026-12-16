package dev.khmercraft.store.api;

import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.service.StoreService;
import io.swagger.v3.oas.annotations.Hidden;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Store lookups for other services (§20.17). The platform admits only callers with a service token.
 * Not in the exported OpenAPI document, which describes the public API; the contract is
 * {@code contracts/fixtures/internal}.
 */
@Hidden
@RestController
public class InternalStoreController {

    private final StoreService stores;

    public InternalStoreController(StoreService stores) {
        this.stores = stores;
    }

    public record StoreSummary(UUID id, String name, String slug, UUID ownerId, String logoUrl, boolean verified) {

        private static StoreSummary from(Store store) {
            return new StoreSummary(store.getId(), store.getStoreName(), store.getSlug(), store.getUserId(),
                    MediaUrl.publicOrNull(store.getAvatarUrl()), store.isVerified());
        }
    }

    public record StoreSummaries(List<StoreSummary> stores) {
    }

    @GetMapping("/internal/stores/{id}")
    public StoreSummary byId(@PathVariable UUID id) {
        return StoreSummary.from(stores.byId(id));
    }

    @GetMapping("/internal/stores/by-owner/{userId}")
    public StoreSummaries byOwner(@PathVariable UUID userId) {
        return new StoreSummaries(stores.storesOf(userId).stream().map(StoreSummary::from).toList());
    }
}
