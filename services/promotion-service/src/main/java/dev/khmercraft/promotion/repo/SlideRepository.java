package dev.khmercraft.promotion.repo;

import dev.khmercraft.promotion.domain.PromotionSlide;
import dev.khmercraft.promotion.domain.SlidePlacement;
import dev.khmercraft.promotion.domain.SlideStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface SlideRepository extends JpaRepository<PromotionSlide, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from PromotionSlide s where s.id = :id")
    Optional<PromotionSlide> findByIdForUpdate(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from PromotionSlide s where s.id in :ids")
    List<PromotionSlide> findAllByIdForUpdate(Collection<UUID> ids);

    List<PromotionSlide> findBySellerUserIdOrderByCreatedAtDesc(UUID sellerUserId);

    @Query("select s from PromotionSlide s where s.placement = :placement and s.status = :status "
            + "order by s.sortOrder asc, s.createdAt desc")
    List<PromotionSlide> findForCarousel(SlidePlacement placement, SlideStatus status);

    @Query("select s from PromotionSlide s where (:placement is null or s.placement = :placement) "
            + "and (:status is null or s.status = :status) order by s.sortOrder asc, s.createdAt desc")
    List<PromotionSlide> findForAdmin(SlidePlacement placement, SlideStatus status);

    @Query("select coalesce(max(s.sortOrder), 0) from PromotionSlide s where s.placement = :placement")
    int maxSortOrder(SlidePlacement placement);

    @Query("select s.id from PromotionSlide s where s.status in :statuses and s.endDate < :now")
    List<UUID> findExpiredIds(Collection<SlideStatus> statuses, Instant now);

    Optional<PromotionSlide> findByLegacyId(String legacyId);
}
