package dev.khmercraft.order.repo;

import dev.khmercraft.order.domain.OrderSaga;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderSagaRepository extends JpaRepository<OrderSaga, UUID> {

    Optional<OrderSaga> findByOrderId(UUID orderId);

    List<OrderSaga> findByStateAndUpdatedAtBefore(String state, Instant cutoff);
}
