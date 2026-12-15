package dev.khmercraft.auth.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * BR-51 lockout thresholds. Both values are configurable per environment; the documented defaults
 * are five consecutive failures and a fifteen-minute lock.
 */
@ConfigurationProperties("khmercraft.security.login")
public record LoginLockoutProperties(
        @DefaultValue("5") int maxFailedAttempts, @DefaultValue("15m") Duration lockDuration) {

    public LoginLockoutProperties {
        if (maxFailedAttempts < 1) {
            throw new IllegalArgumentException("max-failed-attempts must be at least 1");
        }
        if (lockDuration == null || lockDuration.isZero() || lockDuration.isNegative()) {
            throw new IllegalArgumentException("lock-duration must be positive");
        }
    }
}
