package dev.khmercraft.store.service;

import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.repo.StoreRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates the store that a new seller asked for at registration (AUTH-12, Q-26). */
@Service
public class SellerStoreService {

    private static final Logger log = LoggerFactory.getLogger(SellerStoreService.class);
    private static final String STORE_CREATED = "store.created.v1";

    private final StoreRepository stores;
    private final Outbox outbox;
    private final Clock clock;

    public SellerStoreService(StoreRepository stores, Outbox outbox, Clock clock) {
        this.stores = stores;
        this.outbox = outbox;
        this.clock = clock;
    }

    public record RequestedStore(UUID storeId, String slug, String storeName, String category, String description) {
    }

    record StoreCreated(UUID storeId, UUID ownerId, String name, String slug) {
    }

    /**
     * The id is the one the seller already received. A user who has a store keeps it, whatever the
     * event says, so a repeated event changes nothing. Two sellers who ask for the same name at the
     * same moment collide on the unique slug; the event is then delivered again and gets a suffix.
     */
    @Transactional
    public void create(UUID owner, RequestedStore requested) {
        if (!stores.findByUserId(owner).isEmpty()) {
            log.info("User {} already has a store; the requested store {} is not created", owner, requested.storeId());
            return;
        }
        Instant now = clock.instant();
        Store store = new Store(requested.storeId(), owner, requested.storeName(), freeSlug(requested.slug()),
                requested.category(), requested.description(), now);
        if (stores.hasApprovedApplication(owner)) {
            store.verify(now);
        }
        stores.saveAndFlush(store);
        outbox.append(new OutboxMessage("store", store.getId(), STORE_CREATED,
                new StoreCreated(store.getId(), owner, store.getStoreName(), store.getSlug()),
                "store:" + store.getId() + ":created"));
    }

    /** {@code angkor-silk}, then {@code angkor-silk-2}, {@code angkor-silk-3} and so on (§5.2). */
    private String freeSlug(String wanted) {
        String slug = wanted;
        for (int suffix = 2; stores.existsBySlug(slug); suffix++) {
            slug = wanted + "-" + suffix;
        }
        return slug;
    }
}
