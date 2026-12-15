package dev.khmercraft.auth.repo;

import dev.khmercraft.auth.domain.WishlistItem;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Wishlist access. Every query is scoped by {@code userId}, so one user's list can never expose or
 * modify another user's items (A-7). The insert relies on {@code unique (user_id, product_id)} and
 * {@code ON CONFLICT DO NOTHING} to stay idempotent under concurrent retries (A-8, Q-13).
 */
public interface WishlistItemRepository extends JpaRepository<WishlistItem, UUID> {

    @Query("""
            select w from WishlistItem w
            where w.userId = :userId
            order by w.createdAt desc, w.id desc
            """)
    List<WishlistItem> findNewestFirstByUser(@Param("userId") UUID userId);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into wishlist_items (id, user_id, product_id, created_at)
            values (:id, :userId, :productId, :createdAt)
            on conflict (user_id, product_id) do nothing
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("userId") UUID userId,
            @Param("productId") UUID productId,
            @Param("createdAt") Instant createdAt);

    long deleteByUserIdAndProductId(UUID userId, UUID productId);
}
