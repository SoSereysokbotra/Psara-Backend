package dev.khmercraft.payout.repo;

import dev.khmercraft.payout.domain.PayoutAccount;
import dev.khmercraft.payout.domain.PayoutAccountStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PayoutAccountRepository extends JpaRepository<PayoutAccount, UUID> {

    Optional<PayoutAccount> findByStoreId(UUID storeId);

    List<PayoutAccount> findAllByOrderByUpdatedAtDesc();

    List<PayoutAccount> findByStatusOrderByUpdatedAtDesc(PayoutAccountStatus status);

    long countByStatus(PayoutAccountStatus status);

    Optional<PayoutAccount> findByLegacyId(String legacyId);
}
