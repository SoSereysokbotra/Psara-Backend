package dev.khmercraft.store.repo;

import dev.khmercraft.store.domain.StoreSubcategory;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StoreSubcategoryRepository extends JpaRepository<StoreSubcategory, UUID> {

    List<StoreSubcategory> findByStoreCategoryIdOrderBySortOrderAscIdAsc(UUID storeCategoryId);

    Optional<StoreSubcategory> findByIdAndStoreCategoryId(UUID id, UUID storeCategoryId);

    boolean existsByStoreCategoryIdAndSlug(UUID storeCategoryId, String slug);
}
