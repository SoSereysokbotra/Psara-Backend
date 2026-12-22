package dev.khmercraft.promotion.repo;

import dev.khmercraft.promotion.domain.PromotionCampaign;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CampaignRepository extends JpaRepository<PromotionCampaign, UUID> {

    List<PromotionCampaign> findAllByOrderByCreatedAtDesc();

    Optional<PromotionCampaign> findByLegacyId(String legacyId);

    /** Serialises the one-time default-campaign seed across replicas (released at commit). */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtext('promotion.default-campaign')) AS text)", nativeQuery = true)
    String lockSeed();
}
