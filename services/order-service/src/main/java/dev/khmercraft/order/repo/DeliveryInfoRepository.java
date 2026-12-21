package dev.khmercraft.order.repo;

import dev.khmercraft.order.domain.DeliveryInfo;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeliveryInfoRepository extends JpaRepository<DeliveryInfo, UUID> {

    List<DeliveryInfo> findByOrderIdIn(Collection<UUID> orderIds);
}
