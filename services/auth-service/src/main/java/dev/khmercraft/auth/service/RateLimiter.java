package dev.khmercraft.auth.service;

import dev.khmercraft.auth.config.RateLimitProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis-backed fixed-window rate limits for the credential endpoints (spec §8.6,
 * SECURITY_ARCHITECTURE §5). The counter and its expiry are set atomically in the same Lua script, so
 * a crash between the increment and the expiry cannot leave a key that never resets. Limits are
 * shared across replicas through Redis.
 *
 * <p>If Redis is unavailable the limiter degrades to a <b>finite per-instance</b> budget with the same
 * documented limits and logs a warning; it never fails open to unlimited. The lockout (BR-51) is a
 * separate, database-backed control and is unaffected by a Redis outage.
 */
@Component
public class RateLimiter {

    /** {@code khmercraft:auth:rate:<group>:<scope>}; the scope is the client IP plus a hashed email. */
    public static final String KEY_PREFIX = "khmercraft:auth:rate:";

    private static final Logger LOG = LoggerFactory.getLogger(RateLimiter.class);
    private static final int MAX_LOCAL_WINDOWS = 10_000;

    private static final String INCREMENT_AND_EXPIRE = """
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
              redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return {current, redis.call('PTTL', KEYS[1])}
            """;

    private static final DefaultRedisScript<List> SCRIPT =
            new DefaultRedisScript<>(INCREMENT_AND_EXPIRE, List.class);

    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;
    private final Clock clock;
    private final ConcurrentMap<String, LocalWindow> localWindows = new ConcurrentHashMap<>();

    public RateLimiter(StringRedisTemplate redis, RateLimitProperties properties, Clock clock) {
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
    }

    /** The documented limit groups (spec §8.6). */
    public enum Group {
        LOGIN,
        REGISTRATION,
        PASSWORD;

        String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** @param retryAfterSeconds at least 1, the value for the {@code Retry-After} header */
    public record Decision(boolean allowed, long retryAfterSeconds) {

        static Decision permit() {
            return new Decision(true, 0);
        }
    }

    /**
     * Consumes one request from {@code group}'s budget for {@code scope}.
     *
     * @param scope a value from {@link #scope(String, String)}; never contains the raw email
     */
    public Decision consume(Group group, String scope) {
        RateLimitProperties.Budget budget = budget(group);
        String key = KEY_PREFIX + group.key() + ":" + scope;
        try {
            List<?> result = redis.execute(
                    SCRIPT, List.of(key), Long.toString(budget.window().toMillis()));
            if (result == null || result.size() < 2) {
                return localFallback(key, budget);
            }
            long count = ((Number) result.get(0)).longValue();
            long ttlMillis = ((Number) result.get(1)).longValue();
            if (count <= budget.limit()) {
                return Decision.permit();
            }
            return new Decision(false, retryAfterSeconds(ttlMillis, budget.window()));
        } catch (RuntimeException unavailable) {
            LOG.warn("Redis rate limit {} unavailable; using the per-instance fallback", group);
            return localFallback(key, budget);
        }
    }

    /**
     * Builds a limit scope from the client address and, when the endpoint carries one, the email.
     * Only a truncated SHA-256 of the normalised email is used, so Redis never stores an address.
     */
    public static String scope(String ip, String email) {
        String address = ip == null || ip.isBlank() ? "unknown" : ip;
        String emailPart = email == null || email.isBlank()
                ? "-"
                : sha256(email.trim().toLowerCase(Locale.ROOT)).substring(0, 16);
        return address + "|" + emailPart;
    }

    private RateLimitProperties.Budget budget(Group group) {
        return switch (group) {
            case LOGIN -> properties.login();
            case REGISTRATION -> properties.registration();
            case PASSWORD -> properties.password();
        };
    }

    private static long retryAfterSeconds(long ttlMillis, Duration window) {
        long remaining = ttlMillis > 0 ? ttlMillis : window.toMillis();
        return Math.max(1, (remaining + 999) / 1_000);
    }

    private Decision localFallback(String key, RateLimitProperties.Budget budget) {
        if (localWindows.size() > MAX_LOCAL_WINDOWS) {
            localWindows.clear();
        }
        LocalWindow window = localWindows.computeIfAbsent(key, ignored -> new LocalWindow());
        long now = clock.millis();
        synchronized (window) {
            if (now >= window.resetAt) {
                window.count = 0;
                window.resetAt = now + budget.window().toMillis();
            }
            window.count++;
            if (window.count <= budget.limit()) {
                return Decision.permit();
            }
            return new Decision(false, retryAfterSeconds(window.resetAt - now, budget.window()));
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the JLS", exception);
        }
    }

    private static final class LocalWindow {

        private long count;
        private long resetAt;
    }
}
