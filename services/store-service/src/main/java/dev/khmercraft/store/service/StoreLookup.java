package dev.khmercraft.store.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.OwnershipGuard;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.repo.StoreRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Finds the store a request is about. Every way of not finding it gives the same 404 (BR-56). */
@Component
class StoreLookup {

    private static final String NOT_FOUND = "Store not found";

    private final StoreRepository stores;

    StoreLookup(StoreRepository stores) {
        this.stores = stores;
    }

    /** A store that shoppers may see, by UUID or slug. */
    Store open(String idOrSlug) {
        return asUuid(idOrSlug)
                .flatMap(stores::findById)
                .or(() -> stores.findBySlug(idOrSlug))
                .filter(Store::isOpen)
                .orElseThrow(StoreLookup::notFound);
    }

    Store owned(String storeId, UUID caller) {
        Store store = asUuid(storeId).flatMap(stores::findById).orElseThrow(StoreLookup::notFound);
        OwnershipGuard.requireOwned(store.isOwnedBy(caller), ErrorCode.STORE_NOT_FOUND, NOT_FOUND);
        return store;
    }

    static PlatformException notFound() {
        return new PlatformException(ErrorCode.STORE_NOT_FOUND, NOT_FOUND);
    }

    static Optional<UUID> asUuid(String value) {
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException notAnId) {
            return Optional.empty();
        }
    }
}
