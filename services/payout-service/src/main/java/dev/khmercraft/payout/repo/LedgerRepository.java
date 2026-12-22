package dev.khmercraft.payout.repo;

import dev.khmercraft.payout.domain.LedgerEntry;
import dev.khmercraft.payout.domain.LedgerStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface LedgerRepository extends JpaRepository<LedgerEntry, UUID> {

    boolean existsByOrderId(UUID orderId);

    List<LedgerEntry> findByOrderId(UUID orderId);

    List<LedgerEntry> findByStatus(LedgerStatus status);

    List<LedgerEntry> findByStatusIn(Collection<LedgerStatus> statuses);

    List<LedgerEntry> findByStoreIdAndStatusOrderByDeliveredAtDesc(UUID storeId, LedgerStatus status);

    List<LedgerEntry> findByStoreIdAndOrderIdIn(UUID storeId, Collection<UUID> orderIds);

    /** The store's ready lines, locked so two payouts for one store cannot take the same line (BR-24). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT l FROM LedgerEntry l
            WHERE l.storeId = :storeId AND l.status = :status AND l.availableAt <= :now
            ORDER BY l.deliveredAt
            """)
    List<LedgerEntry> lockReady(UUID storeId, LedgerStatus status, Instant now);
}
