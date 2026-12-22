package dev.khmercraft.payout.repo;

import dev.khmercraft.payout.domain.PayoutAudit;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PayoutAuditRepository extends JpaRepository<PayoutAudit, UUID> {
}
