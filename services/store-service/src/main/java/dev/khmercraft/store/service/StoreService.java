package dev.khmercraft.store.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.store.domain.OnboardingStatus;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.repo.StoreRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Store reads: the public directory and detail, the owner's view, and lookups for other services. */
@Service
public class StoreService {

    private static final int MAX_LIMIT = 60;
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id"));

    private final StoreRepository stores;
    private final StoreLookup lookup;

    public StoreService(StoreRepository stores, StoreLookup lookup) {
        this.stores = stores;
        this.lookup = lookup;
    }

    /** Every store that finished onboarding, verified or not (STORE-1). */
    @Transactional(readOnly = true)
    public Page<Store> directory(int page, int limit) {
        Map<String, String> invalid = new LinkedHashMap<>();
        if (page < 1) {
            invalid.put("page", "must be at least 1");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            invalid.put("limit", "must be between 1 and " + MAX_LIMIT);
        }
        if (!invalid.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid query parameters", invalid);
        }
        return stores.findByOnboardingStatus(
                OnboardingStatus.COMPLETED, PageRequest.of(page - 1, limit, NEWEST_FIRST));
    }

    @Transactional(readOnly = true)
    public Store publicStore(String idOrSlug) {
        return lookup.open(idOrSlug);
    }

    @Transactional(readOnly = true)
    public List<Store> storesOf(UUID userId) {
        return stores.findByUserId(userId);
    }

    @Transactional(readOnly = true)
    public Store ownStore(String storeId, UUID caller) {
        return lookup.owned(storeId, caller);
    }

    /** For other services, which also ask about a store that is not open yet. */
    @Transactional(readOnly = true)
    public Store byId(UUID id) {
        return stores.findById(id).orElseThrow(StoreLookup::notFound);
    }
}
