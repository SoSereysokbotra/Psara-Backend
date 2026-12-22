package dev.khmercraft.pos.repo;

import dev.khmercraft.pos.domain.PosRefundLine;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PosRefundLineRepository extends JpaRepository<PosRefundLine, UUID> {

    List<PosRefundLine> findByRefundIdIn(Collection<UUID> refundIds);
}
