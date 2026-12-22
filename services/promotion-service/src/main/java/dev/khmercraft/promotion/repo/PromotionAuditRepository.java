package dev.khmercraft.promotion.repo;

import dev.khmercraft.promotion.domain.PromotionAudit;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PromotionAuditRepository extends JpaRepository<PromotionAudit, UUID> {
}
