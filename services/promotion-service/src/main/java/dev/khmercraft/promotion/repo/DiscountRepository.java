package dev.khmercraft.promotion.repo;

import dev.khmercraft.promotion.domain.Discount;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface DiscountRepository extends JpaRepository<Discount, UUID> {

    List<Discount> findByStoreIdOrderByCreatedAtDesc(UUID storeId);

    Optional<Discount> findByIdAndStoreId(UUID id, UUID storeId);

    @Query("select count(d) > 0 from Discount d where d.storeId = :storeId and upper(d.code) = upper(:code)")
    boolean codeTaken(UUID storeId, String code);

    Optional<Discount> findByLegacyId(String legacyId);
}
