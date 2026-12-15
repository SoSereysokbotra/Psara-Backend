package dev.khmercraft.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.security.AccessTokenStatusCheck.Status;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.security.oauth2.jwt.Jwt;

class AuthAccessTokenStatusCheckTest {

    private static final UUID USER_ID = UUID.randomUUID();

    private final UserRepository users = mock(UserRepository.class);
    private final AccessTokenDenylist denylist = mock(AccessTokenDenylist.class);
    private final AuthAccessTokenStatusCheck check = new AuthAccessTokenStatusCheck(users, denylist);

    @Test
    void matchingVersionIsCurrent() {
        when(users.findTokenVersionById(USER_ID)).thenReturn(Optional.of(2));

        assertThat(check.check(token("jti-1", 2))).isEqualTo(Status.CURRENT);
    }

    @Test
    void olderVersionOrMissingAccountIsStale() {
        when(users.findTokenVersionById(USER_ID)).thenReturn(Optional.of(3));
        assertThat(check.check(token("jti-1", 2))).isEqualTo(Status.STALE);

        when(users.findTokenVersionById(USER_ID)).thenReturn(Optional.empty());
        assertThat(check.check(token("jti-1", 2))).isEqualTo(Status.STALE);
    }

    @Test
    void denylistedTokenIsRevokedEvenWithACurrentVersion() {
        when(denylist.isDenied("jti-1")).thenReturn(true);
        when(users.findTokenVersionById(USER_ID)).thenReturn(Optional.of(2));

        assertThat(check.check(token("jti-1", 2))).isEqualTo(Status.REVOKED);
    }

    /** Q-49 default: a Redis outage skips the denylist but never skips the version check. */
    @Test
    void redisOutageFallsBackToTheVersionCheck() {
        when(denylist.isDenied("jti-1")).thenThrow(new RedisConnectionFailureException("down"));
        when(users.findTokenVersionById(USER_ID)).thenReturn(Optional.of(2));
        assertThat(check.check(token("jti-1", 2))).isEqualTo(Status.CURRENT);

        when(users.findTokenVersionById(USER_ID)).thenReturn(Optional.of(5));
        assertThat(check.check(token("jti-1", 2))).isEqualTo(Status.STALE);
    }

    private static Jwt token(String jti, int version) {
        Instant now = Instant.now();
        return Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(USER_ID.toString())
                .jti(jti)
                .claim("ver", version)
                .claim("role", "BUYER")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(900))
                .build();
    }
}
