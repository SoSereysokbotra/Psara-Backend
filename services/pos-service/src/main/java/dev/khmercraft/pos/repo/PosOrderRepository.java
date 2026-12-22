package dev.khmercraft.pos.repo;

import dev.khmercraft.pos.domain.PosOrder;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PosOrderRepository extends JpaRepository<PosOrder, UUID>, JpaSpecificationExecutor<PosOrder> {

    Optional<PosOrder> findByIdAndStoreId(UUID id, UUID storeId);

    Optional<PosOrder> findByKhqrTranId(String khqrTranId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PosOrder o where o.id = :id")
    Optional<PosOrder> lockById(UUID id);

    @Query("select o.id from PosOrder o where o.shiftId = :shiftId order by o.createdAt asc, o.id asc")
    List<UUID> idsOfShift(UUID shiftId);

    @Query("select o from PosOrder o where o.shiftId in :shiftIds")
    List<PosOrder> findByShiftIds(Collection<UUID> shiftIds);

    /** Paid, not voided sales of a store created in {@code [from, to)} (POS-9). */
    @Query("""
            select o from PosOrder o
            where o.storeId = :storeId and o.voided = false
              and o.paymentStatus = dev.khmercraft.pos.domain.PosPaymentStatus.PAID
              and o.createdAt >= :from and o.createdAt < :to
            """)
    List<PosOrder> reportable(UUID storeId, Instant from, Instant to);
}
