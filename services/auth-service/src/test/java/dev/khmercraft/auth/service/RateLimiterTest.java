package dev.khmercraft.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.auth.config.RateLimitProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/** The Redis path, the fail-closed local fallback and the key scope of {@link RateLimiter}. */
class RateLimiterTest {

    private static final RateLimitProperties PROPERTIES = new RateLimitProperties(
            2, Duration.ofMinutes(15),
            3, Duration.ofHours(1),
            2, Duration.ofMinutes(15));

    @Test
    void allowsUpToTheLimitAndReportsTheRedisTtlOnRefusal() {
        List<String> keys = new ArrayList<>();
        StringRedisTemplate redis = redisReturning(keys, List.of(6L, 45_000L));
        RateLimiter limiter = new RateLimiter(redis, PROPERTIES, Clock.systemUTC());

        RateLimiter.Decision decision = limiter.consume(
                RateLimiter.Group.LOGIN, RateLimiter.scope("203.0.113.9", "buyer@example.dev"));

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfterSeconds()).isEqualTo(45);
        assertThat(keys).singleElement().asString()
                .startsWith(RateLimiter.KEY_PREFIX + "login:203.0.113.9|");
    }

    @Test
    void acceptsRequestsWithinTheLimit() {
        RateLimiter limiter = new RateLimiter(
                redisReturning(new ArrayList<>(), List.of(2L, 120_000L)), PROPERTIES, Clock.systemUTC());

        assertThat(limiter.consume(RateLimiter.Group.REGISTRATION, "203.0.113.9|-").allowed()).isTrue();
    }

    @Test
    void redisOutageFallsBackToAFinitePerInstanceBudget() {
        StringRedisTemplate unavailable = unavailableRedis();
        RateLimiter limiter = new RateLimiter(unavailable, PROPERTIES, Clock.systemUTC());
        String scope = RateLimiter.scope("203.0.113.9", "buyer@example.dev");

        assertThat(limiter.consume(RateLimiter.Group.LOGIN, scope).allowed()).isTrue();
        assertThat(limiter.consume(RateLimiter.Group.LOGIN, scope).allowed()).isTrue();
        RateLimiter.Decision third = limiter.consume(RateLimiter.Group.LOGIN, scope);

        assertThat(third.allowed()).isFalse();
        assertThat(third.retryAfterSeconds()).isBetween(1L, 15L * 60L);
    }

    @Test
    void theLocalWindowResetsWhenItsWindowEnds() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-11T08:00:00Z"));
        RateLimiter limiter = new RateLimiter(unavailableRedis(), PROPERTIES, clock);
        String scope = RateLimiter.scope("203.0.113.9", null);

        assertThat(limiter.consume(RateLimiter.Group.PASSWORD, scope).allowed()).isTrue();
        assertThat(limiter.consume(RateLimiter.Group.PASSWORD, scope).allowed()).isTrue();
        assertThat(limiter.consume(RateLimiter.Group.PASSWORD, scope).allowed()).isFalse();

        clock.advance(Duration.ofMinutes(15));

        assertThat(limiter.consume(RateLimiter.Group.PASSWORD, scope).allowed()).isTrue();
    }

    @Test
    void scopeNeverContainsTheRawEmail() {
        String scope = RateLimiter.scope("203.0.113.9", " Buyer@Example.dev ");

        assertThat(scope).startsWith("203.0.113.9|").doesNotContain("Buyer@").doesNotContainIgnoringCase("example");
    }

    private static StringRedisTemplate redisReturning(List<String> capturedKeys, List<Long> result) {
        return new StringRedisTemplate() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
                capturedKeys.addAll(keys);
                return (T) result;
            }
        };
    }

    private static StringRedisTemplate unavailableRedis() {
        return new StringRedisTemplate() {
            @Override
            public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
                throw new RedisConnectionFailureException("redis is down");
            }
        };
    }

    private static final class MutableClock extends Clock {

        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
