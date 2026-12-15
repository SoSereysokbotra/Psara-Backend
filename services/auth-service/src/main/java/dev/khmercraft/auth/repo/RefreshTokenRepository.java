package dev.khmercraft.auth.repo;

import dev.khmercraft.auth.domain.RefreshToken;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    /**
     * Locks the presented token row so two concurrent refreshes cannot both rotate it; the loser
     * then sees the committed revocation and is treated as reuse (AUTH-8).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select token from RefreshToken token where token.tokenHash = :tokenHash")
    Optional<RefreshToken> findForUpdateByTokenHash(@Param("tokenHash") String tokenHash);

    /**
     * Revokes every live refresh token of a user, across all families (password reset/change and
     * suspension, spec §8.1).
     */
    @Modifying(flushAutomatically = true)
    @Query("update RefreshToken token set token.revokedAt = :at "
            + "where token.userId = :userId and token.revokedAt is null")
    int revokeAllForUser(@Param("userId") UUID userId, @Param("at") Instant at);

    /** Locks one row by id while walking a family chain for revocation. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select token from RefreshToken token where token.id = :id")
    Optional<RefreshToken> findForUpdateById(@Param("id") UUID id);
}
