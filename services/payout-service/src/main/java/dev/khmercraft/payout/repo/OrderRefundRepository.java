package dev.khmercraft.payout.repo;

import dev.khmercraft.payout.domain.OrderRefund;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OrderRefundRepository extends JpaRepository<OrderRefund, UUID> {

    boolean existsByEventId(UUID eventId);

    @Query("SELECT COALESCE(SUM(r.amount), 0) FROM OrderRefund r WHERE r.orderId = :orderId")
    BigDecimal totalRefunded(UUID orderId);
}
