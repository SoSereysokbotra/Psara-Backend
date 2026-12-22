package dev.khmercraft.payment.repo;

import dev.khmercraft.payment.domain.PaymentIntent;
import dev.khmercraft.payment.domain.PaymentIntentStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PaymentIntentRepository extends JpaRepository<PaymentIntent, UUID> {

    Optional<PaymentIntent> findByIdempotencyKey(String idempotencyKey);

    Optional<PaymentIntent> findByOrderId(UUID orderId);

    Optional<PaymentIntent> findByPromotionSlideId(UUID promotionSlideId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PaymentIntent p where p.id = :id")
    Optional<PaymentIntent> findByIdForUpdate(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PaymentIntent p where p.orderId = :orderId")
    Optional<PaymentIntent> findByOrderIdForUpdate(UUID orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PaymentIntent p where p.promotionSlideId = :slideId")
    Optional<PaymentIntent> findByPromotionSlideIdForUpdate(UUID slideId);

    List<PaymentIntent> findByStatusAndExpiresAtBefore(PaymentIntentStatus status, Instant cutoff);
}
