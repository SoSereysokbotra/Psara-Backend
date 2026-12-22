package dev.khmercraft.payout.repo;

import dev.khmercraft.payout.domain.PayoutStatus;
import dev.khmercraft.payout.domain.SellerPayout;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface SellerPayoutRepository extends JpaRepository<SellerPayout, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM SellerPayout p WHERE p.id = :id")
    Optional<SellerPayout> findByIdForUpdate(UUID id);

    boolean existsByStoreIdAndStatus(UUID storeId, PayoutStatus status);

    List<SellerPayout> findTop50ByStoreIdOrderByCreatedAtDesc(UUID storeId);

    List<SellerPayout> findByStatus(PayoutStatus status);

    Page<SellerPayout> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<SellerPayout> findByStatusOrderByCreatedAtDesc(PayoutStatus status, Pageable pageable);

    Page<SellerPayout> findByStoreIdOrderByCreatedAtDesc(UUID storeId, Pageable pageable);

    Page<SellerPayout> findByStatusAndStoreIdOrderByCreatedAtDesc(PayoutStatus status, UUID storeId, Pageable pageable);

    @Query("SELECT COALESCE(SUM(p.amount), 0) FROM SellerPayout p WHERE p.status = :status")
    BigDecimal totalAmount(PayoutStatus status);

    boolean existsByLegacyId(String legacyId);

    /** Per-store paid history for the admin balances screen. */
    interface PaidTotal {
        UUID getStoreId();

        Instant getLastPaidAt();

        BigDecimal getTotalPaid();
    }

    @Query("""
            SELECT p.storeId AS storeId, MAX(p.paidAt) AS lastPaidAt, SUM(p.amount) AS totalPaid
            FROM SellerPayout p WHERE p.status = :status GROUP BY p.storeId
            """)
    List<PaidTotal> paidTotals(PayoutStatus status);
}
