package dev.khmercraft.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis denylist of access-token ids (spec §9 row 3, ADR-0004): a logged-out access token's
 * {@code jti} is stored until the token's own {@code exp}, so the entry disappears exactly when the
 * token would have stopped working anyway and the set never grows without bound.
 *
 * <p>The key format is a cross-service contract: every resource server that enforces the denylist
 * reads the same key (SECURITY_ARCHITECTURE.md §2). Only the {@code jti} is stored, never the token.
 */
@Component
public class AccessTokenDenylist {

    /** {@code khmercraft:auth:denylist:jti:<jti>}; value is a constant marker. */
    public static final String KEY_PREFIX = "khmercraft:auth:denylist:jti:";

    private static final String MARKER = "1";

    private final StringRedisTemplate redis;
    private final Clock clock;

    public AccessTokenDenylist(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    /**
     * Denylists {@code tokenId} until {@code expiresAt}. A token without an id or already expired
     * needs no entry, so nothing is written.
     *
     * @return whether an entry was written
     */
    public boolean deny(String tokenId, Instant expiresAt) {
        if (tokenId == null || tokenId.isBlank() || expiresAt == null) {
            return false;
        }
        Duration remaining = Duration.between(clock.instant(), expiresAt);
        if (remaining.isNegative() || remaining.isZero()) {
            return false;
        }
        redis.opsForValue().set(key(tokenId), MARKER, remaining);
        return true;
    }

    public boolean isDenied(String tokenId) {
        if (tokenId == null || tokenId.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(redis.hasKey(key(tokenId)));
    }

    static String key(String tokenId) {
        return KEY_PREFIX + tokenId;
    }
}
