package dev.khmercraft.pos.repo;

import dev.khmercraft.pos.domain.PosOrderLine;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PosOrderLineRepository extends JpaRepository<PosOrderLine, UUID> {

    List<PosOrderLine> findByOrderIdOrderByIdAsc(UUID orderId);

    List<PosOrderLine> findByOrderIdIn(Collection<UUID> orderIds);
}
