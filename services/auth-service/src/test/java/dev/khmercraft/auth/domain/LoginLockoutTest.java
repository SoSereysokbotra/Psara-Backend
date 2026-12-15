package dev.khmercraft.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.auth.config.LoginLockoutProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LoginLockoutTest {

    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final UUID ID = UUID.fromString("01900000-0000-7000-8000-000000000002");

    private final LoginLockout lockout = new LoginLockout(new LoginLockoutProperties(5, Duration.ofMinutes(15)));

    @Test
    void locksAfterFiveConsecutiveFailuresAndClearsTheCounter() {
        User user = newAccount();

        for (int attempt = 1; attempt <= 4; attempt++) {
            lockout.recordFailure(user, NOW);
            assertThat(user.getFailedLoginAttempts()).isEqualTo(attempt);
            assertThat(user.isLockedAt(NOW)).isFalse();
        }

        lockout.recordFailure(user, NOW);

        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLockedUntil()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(lockout.isLocked(user, NOW)).isTrue();
        assertThat(lockout.isLocked(user, NOW.plus(Duration.ofMinutes(16)))).isFalse();
    }

    @Test
    void failuresDuringAnActiveLockDoNotExtendIt() {
        User user = newAccount();
        for (int attempt = 1; attempt <= 5; attempt++) {
            lockout.recordFailure(user, NOW);
        }
        Instant lockedUntil = user.getLockedUntil();

        lockout.recordFailure(user, NOW.plus(Duration.ofMinutes(1)));

        assertThat(user.getLockedUntil()).isEqualTo(lockedUntil);
        assertThat(user.getFailedLoginAttempts()).isZero();
    }

    @Test
    void successClearsCounterAndLock() {
        User user = newAccount();
        user.lockUntil(NOW.minus(Duration.ofMinutes(1)));
        user.recordFailedLogin();

        lockout.recordSuccess(user);

        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLockedUntil()).isNull();
    }

    private static User newAccount() {
        return User.newAccount(ID, "Dara", "dara@example.com", "hash", UserRole.BUYER);
    }
}
