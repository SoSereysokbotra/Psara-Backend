package dev.khmercraft.payment.repo;

import dev.khmercraft.payment.domain.PaywayTransaction;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PaywayTransactionRepository extends JpaRepository<PaywayTransaction, UUID> {

    Optional<PaywayTransaction> findByTranId(String tranId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from PaywayTransaction t where t.tranId = :tranId")
    Optional<PaywayTransaction> findByTranIdForUpdate(String tranId);

    List<PaywayTransaction> findByOrderIdAndStatus(UUID orderId, String status);

    List<PaywayTransaction> findByPromotionSlideIdAndStatus(UUID promotionSlideId, String status);

    List<PaywayTransaction> findByStatusAndPaidAtBetween(String status, Instant start, Instant end);
}
