package dev.khmercraft.payment.repo;

import dev.khmercraft.payment.domain.SubscriptionPayment;
import dev.khmercraft.payment.domain.SubscriptionPaymentStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface SubscriptionPaymentRepository extends JpaRepository<SubscriptionPayment, UUID> {

    Optional<SubscriptionPayment> findByTranId(String tranId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SubscriptionPayment s where s.id = :id")
    Optional<SubscriptionPayment> findByIdForUpdate(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SubscriptionPayment s where s.tranId = :tranId")
    Optional<SubscriptionPayment> findByTranIdForUpdate(String tranId);

    List<SubscriptionPayment> findByStatusAndCreatedAtBefore(SubscriptionPaymentStatus status, Instant cutoff);

    Page<SubscriptionPayment> findByStoreIdOrderByCreatedAtDesc(UUID storeId, Pageable pageable);

    Page<SubscriptionPayment> findByStatusOrderByCreatedAtDesc(SubscriptionPaymentStatus status, Pageable pageable);

    Page<SubscriptionPayment> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
