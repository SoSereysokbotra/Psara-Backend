package dev.khmercraft.auth.repo;

import dev.khmercraft.auth.domain.User;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID>, JpaSpecificationExecutor<User> {

    Optional<User> findByEmailIgnoreCase(String email);

    Optional<User> findByTelegramId(String telegramId);

    /**
     * Login reads the row under a write lock so concurrent failed attempts cannot lose an increment
     * and let an attacker exceed the BR-51 budget. Email verification uses the same lock before it
     * starts a session.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where lower(u.email) = lower(:email)")
    Optional<User> findForLogin(@Param("email") String email);

    /** The live {@code token_version} of an account, for the per-request {@code ver} check (BR-53). */
    @Query("select u.tokenVersion from User u where u.id = :id")
    Optional<Integer> findTokenVersionById(@Param("id") UUID id);

    /** Change-password locks the account row so two concurrent changes cannot interleave. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findForUpdateById(@Param("id") UUID id);
}
