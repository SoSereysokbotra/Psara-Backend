package dev.khmercraft.payment.repo;

import dev.khmercraft.payment.domain.StoreSubscription;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface StoreSubscriptionRepository extends JpaRepository<StoreSubscription, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from StoreSubscription s where s.storeId = :storeId")
    Optional<StoreSubscription> findByStoreIdForUpdate(UUID storeId);
}
