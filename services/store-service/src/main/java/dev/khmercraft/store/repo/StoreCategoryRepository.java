package dev.khmercraft.store.repo;

import dev.khmercraft.store.domain.StoreCategory;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StoreCategoryRepository extends JpaRepository<StoreCategory, UUID> {

    @EntityGraph(attributePaths = "subcategories")
    List<StoreCategory> findByStoreIdOrderBySortOrderAscIdAsc(UUID storeId);

    @EntityGraph(attributePaths = "subcategories")
    List<StoreCategory> findByStoreIdAndVisibleTrueOrderBySortOrderAscIdAsc(UUID storeId);
}
