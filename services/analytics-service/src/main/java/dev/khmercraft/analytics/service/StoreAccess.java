package dev.khmercraft.analytics.service;

import dev.khmercraft.analytics.client.StoreClient;
import dev.khmercraft.analytics.client.StoreClient.StoreSummary;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Which store a seller may read (ANA-4). The local {@code dim_store} answers first; a store it has not seen yet is
 * asked of store-service. Another seller's store, or an unknown one, is {@code 404 STORE_NOT_FOUND} (A-7).
 */
@Component
public class StoreAccess {

    private final JdbcTemplate jdbc;
    private final StoreClient stores;

    public StoreAccess(JdbcTemplate jdbc, StoreClient stores) {
        this.jdbc = jdbc;
        this.stores = stores;
    }

    public void requireOwned(UUID callerId, UUID storeId) {
        List<UUID> owner = jdbc.queryForList("SELECT owner_id FROM dim_store WHERE store_id = ?", UUID.class, storeId);
        UUID ownerId = owner.isEmpty() ? stores.find(storeId).map(StoreSummary::ownerId).orElse(null) : owner.get(0);
        if (!callerId.equals(ownerId)) {
            throw notFound();
        }
    }

    /** The caller's store: the oldest one they own, as legacy sellers have one store (Q-120). */
    public UUID storeOf(UUID callerId) {
        List<UUID> local = jdbc.queryForList(
                "SELECT store_id FROM dim_store WHERE owner_id = ? ORDER BY created_at, store_id LIMIT 1", UUID.class, callerId);
        if (!local.isEmpty()) {
            return local.get(0);
        }
        return stores.ownedBy(callerId).stream().map(StoreSummary::id).findFirst().orElseThrow(StoreAccess::notFound);
    }

    private static PlatformException notFound() {
        return new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found");
    }
}
