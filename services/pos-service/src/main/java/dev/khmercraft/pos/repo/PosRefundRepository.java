package dev.khmercraft.pos.repo;

import dev.khmercraft.pos.domain.PosRefund;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PosRefundRepository extends JpaRepository<PosRefund, UUID> {

    Optional<PosRefund> findByOrderIdAndStatus(UUID orderId, String status);

    List<PosRefund> findByOrderIdInAndStatus(Collection<UUID> orderIds, String status);

    List<PosRefund> findTop50ByStoreIdOrderByCreatedAtDesc(UUID storeId);

    /** Completed refunds of a store made in {@code [from, to)} (POS-9). */
    @Query("""
            select r from PosRefund r
            where r.storeId = :storeId and r.status = 'COMPLETED' and r.createdAt >= :from and r.createdAt < :to
            """)
    List<PosRefund> reportable(UUID storeId, Instant from, Instant to);
}
