package dev.khmercraft.store.repo;

import dev.khmercraft.store.domain.Warehouse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface WarehouseRepository extends JpaRepository<Warehouse, UUID> {

    List<Warehouse> findByStoreIdOrderByCreatedAtAscIdAsc(UUID storeId);

    Optional<Warehouse> findByIdAndStoreId(UUID id, UUID storeId);

    boolean existsByStoreIdAndNameIgnoreCase(UUID storeId, String name);

    boolean existsByStoreIdAndNameIgnoreCaseAndIdNot(UUID storeId, String name, UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Warehouse w SET w.isDefault = false WHERE w.storeId = :storeId AND w.isDefault = true")
    int clearDefaultForStore(UUID storeId);
}
