package dev.khmercraft.payout.repo;

import dev.khmercraft.payout.domain.PayoutStore;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PayoutStoreRepository extends JpaRepository<PayoutStore, UUID> {
}
