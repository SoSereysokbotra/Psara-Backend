package dev.khmercraft.store.repo;

import dev.khmercraft.store.domain.StoreCollection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StoreCollectionRepository extends JpaRepository<StoreCollection, UUID> {

    @EntityGraph(attributePaths = "productIds")
    @Query("""
            select c from StoreCollection c
            where c.storeId = :storeId and c.visible = true
            order by c.sortOrder, c.createdAt desc, c.id
            """)
    List<StoreCollection> findVisible(UUID storeId);

    @EntityGraph(attributePaths = "productIds")
    Optional<StoreCollection> findByStoreIdAndIdAndVisibleTrue(UUID storeId, UUID id);

    @EntityGraph(attributePaths = "productIds")
    Optional<StoreCollection> findByStoreIdAndSlugAndVisibleTrue(UUID storeId, String slug);

    @EntityGraph(attributePaths = "productIds")
    List<StoreCollection> findByStoreIdOrderBySortOrderAscCreatedAtDescIdAsc(UUID storeId);

    @EntityGraph(attributePaths = "productIds")
    Optional<StoreCollection> findByIdAndStoreId(UUID id, UUID storeId);

    boolean existsByStoreIdAndSlug(UUID storeId, String slug);
}
