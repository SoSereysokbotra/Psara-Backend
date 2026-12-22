package dev.khmercraft.review.repo;

import dev.khmercraft.review.domain.Review;
import dev.khmercraft.review.domain.ReviewModerationStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ReviewRepository extends JpaRepository<Review, UUID> {

    boolean existsByBuyerIdAndOrderIdAndProductId(UUID buyerId, UUID orderId, UUID productId);

    @EntityGraph(attributePaths = "images")
    Page<Review> findByProductIdAndModerationStatus(
            UUID productId, ReviewModerationStatus status, Pageable pageable);

    @EntityGraph(attributePaths = "images")
    Page<Review> findByStoreId(UUID storeId, Pageable pageable);

    @EntityGraph(attributePaths = "images")
    Page<Review> findByStoreIdAndRating(UUID storeId, int rating, Pageable pageable);

    @EntityGraph(attributePaths = "images")
    Optional<Review> findByIdAndStoreId(UUID id, UUID storeId);

    @Query("""
            SELECT r.rating, COUNT(r)
            FROM Review r
            WHERE r.productId = :productId AND r.moderationStatus = :status
            GROUP BY r.rating
            """)
    List<Object[]> countApprovedRatingsByProduct(UUID productId, ReviewModerationStatus status);

    @Query("""
            SELECT COALESCE(SUM(r.rating), 0), COUNT(r)
            FROM Review r
            WHERE r.productId = :productId AND r.moderationStatus = :status
            """)
    List<Object[]> sumAndCountForProduct(UUID productId, ReviewModerationStatus status);

    @Query("""
            SELECT COALESCE(SUM(r.rating), 0), COUNT(r)
            FROM Review r
            WHERE r.storeId = :storeId AND r.moderationStatus = :status
            """)
    List<Object[]> sumAndCountForStore(UUID storeId, ReviewModerationStatus status);
}
