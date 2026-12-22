package dev.khmercraft.pos.repo;

import dev.khmercraft.pos.domain.PosCashMovement;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PosCashMovementRepository extends JpaRepository<PosCashMovement, UUID> {

    List<PosCashMovement> findByShiftIdInOrderByCreatedAtAscIdAsc(Collection<UUID> shiftIds);
}
