package dev.khmercraft.pos.repo;

import dev.khmercraft.pos.domain.PosRegister;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PosRegisterRepository extends JpaRepository<PosRegister, UUID> {

    List<PosRegister> findByStoreIdOrderByCreatedAtAsc(UUID storeId);

    Optional<PosRegister> findByIdAndStoreId(UUID id, UUID storeId);

    long countByStoreId(UUID storeId);

    boolean existsByStoreIdAndRegisterNumber(UUID storeId, String registerNumber);
}
