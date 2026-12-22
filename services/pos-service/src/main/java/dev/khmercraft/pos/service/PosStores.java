package dev.khmercraft.pos.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.pos.client.StoreClient;
import dev.khmercraft.pos.client.StoreClient.StoreSummary;
import dev.khmercraft.security.CurrentUser;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Every POS route acts on a store the caller owns; any other store is {@code 404 STORE_NOT_FOUND} (A-7). */
@Component
public class PosStores {

    private final StoreClient stores;

    public PosStores(StoreClient stores) {
        this.stores = stores;
    }

    public StoreSummary owned(CurrentUser caller, UUID storeId) {
        return stores.find(storeId)
                .filter(store -> caller.id().equals(store.ownerId()))
                .orElseThrow(() -> new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found"));
    }

    /**
     * The name a POS record shows for the cashier.
     * TODO(decision): auth-service has no {@code GET /internal/users/{id}} yet (§20.17), so the cashier is
     * named after the store. Default applied: the store name. See docs/decisions/open-questions.md Q-106.
     */
    static String cashierName(StoreSummary store) {
        return store.name() == null || store.name().isBlank() ? "Cashier" : store.name();
    }
}
