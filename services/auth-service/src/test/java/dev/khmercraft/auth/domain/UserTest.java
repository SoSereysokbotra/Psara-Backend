package dev.khmercraft.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserTest {

    private static final UUID ID = UUID.fromString("01900000-0000-7000-8000-000000000001");

    @Test
    void newAccountIsActiveUnverifiedBuyer() {
        User user = User.newAccount(ID, "Dara", "dara@example.com", "{bcrypt}hash", UserRole.BUYER);

        assertThat(user.getId()).isEqualTo(ID);
        assertThat(user.getName()).isEqualTo("Dara");
        assertThat(user.getEmail()).isEqualTo("dara@example.com");
        assertThat(user.getPasswordHash()).isEqualTo("{bcrypt}hash");
        assertThat(user.getRole()).isEqualTo(UserRole.BUYER);
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.isEmailVerified()).isFalse();
        assertThat(user.getTokenVersion()).isZero();
        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLegacyId()).isNull();
        assertThat(user.getPhone()).isNull();
        assertThat(user.getTelegramId()).isNull();
        assertThat(user.getLockedUntil()).isNull();
    }

    @Test
    void verificationAndTokenVersionChangesAreTracked() {
        User user = User.newAccount(ID, "Dara", "dara@example.com", "hash", UserRole.SELLER);

        user.markEmailVerified();
        user.bumpTokenVersion();

        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.getTokenVersion()).isEqualTo(1);
        assertThat(user.getRole()).isEqualTo(UserRole.SELLER);
    }

    @Test
    void lockedUntilOnlyLocksUntilItPasses() {
        User user = User.newAccount(ID, "Dara", "dara@example.com", "hash", UserRole.BUYER);
        Instant now = Instant.parse("2026-12-09T00:00:00Z");

        assertThat(user.isLockedAt(now)).isFalse();
        user.lockUntil(now.plusSeconds(60));
        assertThat(user.isLockedAt(now)).isTrue();
        assertThat(user.isLockedAt(now.plusSeconds(61))).isFalse();
        assertThat(user.getLockedUntil()).isEqualTo(now.plusSeconds(60));
    }

    @Test
    void lifecycleCallbacksPopulateTimestamps() {
        User user = User.newAccount(ID, "Dara", "dara@example.com", "hash", UserRole.BUYER);
        // Let the clock move on: a coarse clock hid a second reading in onCreate (BUG-020).
        while (!Instant.now().isAfter(user.getCreatedAt())) {
            Thread.onSpinWait();
        }

        user.onCreate();
        Instant created = user.getCreatedAt();
        Instant updated = user.getUpdatedAt();

        assertThat(created).isNotNull();
        assertThat(updated).isEqualTo(created);

        user.onUpdate();
        assertThat(user.getUpdatedAt()).isAfterOrEqualTo(updated);
    }
}
