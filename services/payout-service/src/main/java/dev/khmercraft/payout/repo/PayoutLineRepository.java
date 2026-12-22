package dev.khmercraft.payout.repo;

import dev.khmercraft.payout.domain.PayoutLine;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PayoutLineRepository extends JpaRepository<PayoutLine, UUID> {

    List<PayoutLine> findByPayoutIdOrderByDeliveredAtDesc(UUID payoutId);

    long countByPayoutId(UUID payoutId);
}
