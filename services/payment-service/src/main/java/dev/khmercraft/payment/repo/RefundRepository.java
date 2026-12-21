package dev.khmercraft.payment.repo;

import dev.khmercraft.payment.domain.Refund;
import dev.khmercraft.payment.domain.RefundStatus;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

    @Query("""
            select coalesce(sum(r.amount), 0)
            from Refund r
            where r.paymentId = :paymentId and r.status <> :excludedStatus
            """)
    BigDecimal sumRefundedAmount(UUID paymentId, RefundStatus excludedStatus);
}
