package dev.khmercraft.auth.repo;

import dev.khmercraft.auth.domain.UserAddress;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Address-book access. Every read excludes soft-deleted rows, and every lookup is scoped by
 * {@code userId} so another user's address is indistinguishable from a missing one (A-7, BR-56).
 */
public interface UserAddressRepository extends JpaRepository<UserAddress, UUID> {

    @Query("""
            select a from UserAddress a
            where a.userId = :userId and a.deletedAt is null
            order by a.defaultAddress desc, a.createdAt asc
            """)
    List<UserAddress> findActiveByUser(@Param("userId") UUID userId);

    Optional<UserAddress> findByIdAndUserIdAndDeletedAtIsNull(UUID id, UUID userId);

    long countByUserIdAndDeletedAtIsNull(UUID userId);

    Optional<UserAddress> findFirstByUserIdAndDeletedAtIsNullOrderByCreatedAtAsc(UUID userId);

    /**
     * Clears the current default before another row becomes the default, so the partial unique index
     * cannot see two defaults at once. The bulk update runs immediately and detaches stale entities.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserAddress a set a.defaultAddress = false
            where a.userId = :userId and a.defaultAddress = true and a.deletedAt is null
            """)
    int clearDefault(@Param("userId") UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserAddress a set a.defaultAddress = true
            where a.id = :id and a.userId = :userId and a.deletedAt is null
            """)
    int markDefault(@Param("userId") UUID userId, @Param("id") UUID id);
}
