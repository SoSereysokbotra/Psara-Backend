package dev.khmercraft.payout.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.payout.client.StoreClient;
import dev.khmercraft.payout.domain.PayoutStore;
import dev.khmercraft.payout.repo.PayoutStoreRepository;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.security.OwnershipGuard;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Store names and owners kept in {@code payout_stores} (Q-76), so balances read local tables only
 * (PHASE-P9 §2.5). A store seen for the first time is looked up in store-service once.
 */
@Component
public class StoreDirectory {

    private static final String NOT_FOUND = "Store not found";

    private final PayoutStoreRepository stores;
    private final StoreClient storeClient;
    private final Clock clock;

    public StoreDirectory(PayoutStoreRepository stores, StoreClient storeClient, Clock clock) {
        this.stores = stores;
        this.storeClient = storeClient;
        this.clock = clock;
    }

    /** The caller's own store; a missing or foreign store is {@code 404 STORE_NOT_FOUND} (A-7). */
    public PayoutStore requireOwned(UUID storeId, CurrentUser caller) {
        PayoutStore store = require(storeId);
        OwnershipGuard.requireOwned(store.getOwnerUserId().equals(caller.id()), ErrorCode.STORE_NOT_FOUND, NOT_FOUND);
        return store;
    }

    public PayoutStore require(UUID storeId) {
        return find(storeId).orElseThrow(() -> new PlatformException(ErrorCode.STORE_NOT_FOUND, NOT_FOUND));
    }

    public Optional<PayoutStore> find(UUID storeId) {
        Optional<PayoutStore> local = stores.findById(storeId);
        if (local.isPresent()) {
            return local;
        }
        return storeClient.find(storeId).map(found -> stores.save(
                new PayoutStore(found.id(), found.name(), found.slug(), found.ownerId(), clock.instant())));
    }

    /** Keeps the name and owner seen on a delivered order; the slug comes from store-service lookups. */
    void remember(UUID storeId, String name, UUID ownerUserId) {
        String safeName = name == null || name.isBlank() ? "Store" : name;
        Optional<PayoutStore> local = stores.findById(storeId);
        if (local.isPresent()) {
            PayoutStore store = local.get();
            store.refresh(safeName, store.getSlug(), ownerUserId, clock.instant());
        } else {
            stores.save(new PayoutStore(storeId, safeName, null, ownerUserId, clock.instant()));
        }
    }
}
