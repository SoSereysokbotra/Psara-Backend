package dev.khmercraft.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class AccessTokenDenylistTest {

    private static final Instant NOW = Instant.parse("2026-12-10T08:00:00Z");

    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private AccessTokenDenylist denylist;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        denylist = new AccessTokenDenylist(redis, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void entryLivesExactlyUntilTheTokenExpires() {
        assertThat(denylist.deny("jti-1", NOW.plusSeconds(600))).isTrue();

        verify(values).set("khmercraft:auth:denylist:jti:jti-1", "1", Duration.ofSeconds(600));
    }

    @Test
    void expiredOrIdlessTokensNeedNoEntry() {
        assertThat(denylist.deny("jti-1", NOW)).isFalse();
        assertThat(denylist.deny("jti-1", NOW.minusSeconds(1))).isFalse();
        assertThat(denylist.deny(null, NOW.plusSeconds(60))).isFalse();
        assertThat(denylist.deny(" ", NOW.plusSeconds(60))).isFalse();
        assertThat(denylist.deny("jti-1", null)).isFalse();

        verify(values, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void lookupReadsTheSameKey() {
        when(redis.hasKey("khmercraft:auth:denylist:jti:jti-2")).thenReturn(true);

        assertThat(denylist.isDenied("jti-2")).isTrue();
        assertThat(denylist.isDenied("jti-3")).isFalse();
        assertThat(denylist.isDenied(null)).isFalse();
    }
}
