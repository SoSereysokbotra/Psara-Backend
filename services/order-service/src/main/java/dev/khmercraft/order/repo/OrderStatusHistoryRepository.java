package dev.khmercraft.order.repo;

import dev.khmercraft.order.domain.OrderStatusHistory;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderStatusHistoryRepository extends JpaRepository<OrderStatusHistory, UUID> {

    List<OrderStatusHistory> findByOrderIdOrderByAtAsc(UUID orderId);

    List<OrderStatusHistory> findByOrderIdInOrderByAtAsc(Collection<UUID> orderIds);
}
