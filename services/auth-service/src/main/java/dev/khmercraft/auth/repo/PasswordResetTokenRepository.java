package dev.khmercraft.auth.repo;

import dev.khmercraft.auth.domain.PasswordResetToken;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, UUID> {

    /** Locks the presented token so two concurrent resets cannot both spend it (BR-55). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select token from PasswordResetToken token where token.tokenHash = :tokenHash")
    Optional<PasswordResetToken> findForUpdateByTokenHash(@Param("tokenHash") String tokenHash);

    /** Spends every other outstanding token of the user once the password has changed (spec §8.5). */
    @Modifying(flushAutomatically = true)
    @Query("update PasswordResetToken token set token.usedAt = :at "
            + "where token.userId = :userId and token.usedAt is null")
    int markAllUnusedAsUsed(@Param("userId") UUID userId, @Param("at") Instant at);
}
