package dev.khmercraft.auth.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Per-service rate limits (spec §8.6, SECURITY_ARCHITECTURE §5). The gateway enforces the shared
 * global budget; these are the defense-in-depth limits inside auth-service, configurable per
 * environment. Defaults are the documented production numbers.
 */
@ConfigurationProperties("khmercraft.security.rate-limit")
public record RateLimitProperties(
        @DefaultValue("5") int loginLimit,
        @DefaultValue("15m") Duration loginWindow,
        @DefaultValue("10") int registrationLimit,
        @DefaultValue("1h") Duration registrationWindow,
        @DefaultValue("5") int passwordLimit,
        @DefaultValue("15m") Duration passwordWindow) {

    public RateLimitProperties {
        requirePositive("login-limit", loginLimit);
        requirePositive("login-window", loginWindow);
        requirePositive("registration-limit", registrationLimit);
        requirePositive("registration-window", registrationWindow);
        requirePositive("password-limit", passwordLimit);
        requirePositive("password-window", passwordWindow);
    }

    private static void requirePositive(String name, int value) {
        if (value < 1) {
            throw new IllegalArgumentException("khmercraft.security.rate-limit." + name + " must be at least 1");
        }
    }

    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("khmercraft.security.rate-limit." + name + " must be positive");
        }
    }

    /** One limit budget: at most {@code limit} requests per {@code window}. */
    public record Budget(int limit, Duration window) {
    }

    public Budget login() {
        return new Budget(loginLimit, loginWindow);
    }

    public Budget registration() {
        return new Budget(registrationLimit, registrationWindow);
    }

    public Budget password() {
        return new Budget(passwordLimit, passwordWindow);
    }
}
