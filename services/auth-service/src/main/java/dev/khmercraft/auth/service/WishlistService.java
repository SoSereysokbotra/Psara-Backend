package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.WishlistItem;
import dev.khmercraft.auth.repo.WishlistItemRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.security.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Wishlist (spec §9 row 24, §20.16): add, remove and merge are idempotent, and a merge accepts at
 * most 200 ids (Q-13). Everything is scoped to the caller.
 *
 * <p>The endpoint list returns the identity-owned part of each entry ({@code productId},
 * {@code addedAt}) because catalog-service does not exist yet and auth-service may not invent product
 * data (A-5). The §19.6 product summary is composed when catalog-service ships in P2 — see Q-53.
 */
@Service
public class WishlistService {

    static final int MAX_MERGE_IDS = 200;

    private final WishlistItemRepository wishlistRepository;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public WishlistService(
            WishlistItemRepository wishlistRepository, IdGenerator idGenerator, Clock clock) {
        this.wishlistRepository = wishlistRepository;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<WishlistItem> list(CurrentUser caller) {
        return wishlistRepository.findNewestFirstByUser(caller.id());
    }

    /** Idempotent: an already saved product keeps the entry and still answers {@code 201}. */
    @Transactional
    public void add(CurrentUser caller, UUID productId) {
        wishlistRepository.insertIfAbsent(idGenerator.nextId(), caller.id(), productId, clock.instant());
    }

    /** Idempotent: removing a product that is not saved is not an error. */
    @Transactional
    public void remove(CurrentUser caller, UUID productId) {
        wishlistRepository.deleteByUserIdAndProductId(caller.id(), productId);
    }

    /**
     * Additive merge of the anonymous {@code localStorage} wishlist (Q-13). Duplicate ids in the
     * request are counted once; the result is the number of newly created entries.
     *
     * <p>Unknown or archived products are skipped silently by the eventual product check; until
     * catalog-service exists every well-formed id is accepted (Q-53).
     */
    @Transactional
    public int merge(CurrentUser caller, List<UUID> productIds) {
        Set<UUID> unique = new LinkedHashSet<>(productIds);
        if (unique.size() > MAX_MERGE_IDS) {
            throw new PlatformException(
                    ErrorCode.VALIDATION_ERROR, "At most " + MAX_MERGE_IDS + " product ids can be merged");
        }
        Instant now = clock.instant();
        int merged = 0;
        for (UUID productId : unique) {
            merged += wishlistRepository.insertIfAbsent(
                    idGenerator.nextId(), caller.id(), productId, now);
        }
        return merged;
    }
}
