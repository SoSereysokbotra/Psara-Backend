package dev.khmercraft.payment.repo;

import dev.khmercraft.payment.domain.PlanPrice;
import dev.khmercraft.payment.domain.SubscriptionPlan;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanPriceRepository extends JpaRepository<PlanPrice, SubscriptionPlan> {

    List<PlanPrice> findByActiveTrueOrderByAmountAsc();
}
