package dev.khmercraft.auth.domain;

import dev.khmercraft.auth.config.LoginLockoutProperties;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * BR-51: five consecutive failed logins lock the account for fifteen minutes (both configurable).
 * The counter lives on the {@code users} row so a restart cannot restore an attacker's budget
 * (SECURITY_ARCHITECTURE §4).
 *
 * <p>While a lock is active, further failures do not extend it: an attacker cannot keep a victim
 * locked out indefinitely by continuing to guess.
 */
@Component
public class LoginLockout {

    private final LoginLockoutProperties properties;

    public LoginLockout(LoginLockoutProperties properties) {
        this.properties = properties;
    }

    public boolean isLocked(User user, Instant now) {
        return user.isLockedAt(now);
    }

    /** Records one failed password check, locking the account once the budget is spent. */
    public void recordFailure(User user, Instant now) {
        if (user.isLockedAt(now)) {
            return;
        }
        if (user.getLockedUntil() != null) {
            // An expired lock starts a fresh budget rather than continuing the old one.
            user.resetFailedLogins();
        }
        user.recordFailedLogin();
        if (user.getFailedLoginAttempts() >= properties.maxFailedAttempts()) {
            // Reset first: the counter restarts at zero, and the lock is what keeps the account closed.
            user.resetFailedLogins();
            user.lockUntil(now.plus(properties.lockDuration()));
        }
    }

    /** Successful authentication clears the counter and any expired lock. */
    public void recordSuccess(User user) {
        user.resetFailedLogins();
    }
}
