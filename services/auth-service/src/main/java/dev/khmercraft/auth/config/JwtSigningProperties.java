package dev.khmercraft.auth.config;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Access/refresh token issuance settings (spec §8.1, Appendix B). Binds the same
 * {@code khmercraft.security.jwt} prefix as the platform verification settings, but only the keys
 * this service signs with; the verifier keys are bound by {@code PlatformJwtProperties}.
 *
 * <p>The RSA private key is security-critical (A-17): it has no default and a missing value fails
 * startup. TTLs mirror the documented environment variables and default to 15 minutes / 7 days.
 *
 * @param privateKey PEM-encoded PKCS#8 RSA private key ({@code JWT_SECRET})
 * @param accessTtl access-token lifetime ({@code JWT_EXPIRES_IN_SECONDS}, default 15 minutes)
 * @param refreshTtl refresh-token lifetime ({@code REFRESH_TOKEN_EXPIRES_IN_DAYS}, default 7 days)
 */
@ConfigurationProperties(prefix = "khmercraft.security.jwt")
public record JwtSigningProperties(String privateKey, Duration accessTtl, Duration refreshTtl) {

    public JwtSigningProperties {
        if (privateKey == null || privateKey.isBlank()) {
            throw new IllegalArgumentException("khmercraft.security.jwt.private-key must be set");
        }
        accessTtl = positiveOr(accessTtl, "khmercraft.security.jwt.access-ttl", Duration.ofMinutes(15));
        refreshTtl = positiveOr(refreshTtl, "khmercraft.security.jwt.refresh-ttl", Duration.ofDays(7));
    }

    private static Duration positiveOr(Duration value, String property, Duration fallback) {
        Duration resolved = Objects.requireNonNullElse(value, fallback);
        if (resolved.isZero() || resolved.isNegative()) {
            throw new IllegalArgumentException(property + " must be positive");
        }
        return resolved;
    }
}
