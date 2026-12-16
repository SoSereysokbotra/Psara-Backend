package dev.khmercraft.store.service;

import dev.khmercraft.store.domain.StoreCategory;
import dev.khmercraft.store.repo.StoreCategoryRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The category tree of one storefront. */
@Service
public class StoreCategoryService {

    private final StoreCategoryRepository categories;
    private final StoreLookup lookup;

    public StoreCategoryService(StoreCategoryRepository categories, StoreLookup lookup) {
        this.categories = categories;
        this.lookup = lookup;
    }

    /** Hidden categories are left out here; the response leaves out hidden subcategories. */
    @Transactional(readOnly = true)
    public List<StoreCategory> visibleTree(String storeIdOrSlug) {
        return categories.findByStoreIdAndVisibleTrueOrderBySortOrderAscIdAsc(lookup.open(storeIdOrSlug).getId());
    }

    @Transactional(readOnly = true)
    public List<StoreCategory> fullTree(String storeId, UUID caller) {
        return categories.findByStoreIdOrderBySortOrderAscIdAsc(lookup.owned(storeId, caller).getId());
    }
}
