package dev.khmercraft.auth.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.data.redis.RedisConnectionFailureException;

class LogoutServiceTest {

    private static final Instant EXPIRES_AT = Instant.parse("2026-12-10T08:15:00Z");

    private final RefreshTokenFamily family = mock(RefreshTokenFamily.class);
    private final AccessTokenDenylist denylist = mock(AccessTokenDenylist.class);
    private final LogoutService logoutService = new LogoutService(family, denylist);

    @Test
    void revokesTheRefreshFamilyBeforeTouchingRedis() {
        logoutService.logout("refresh-value", "jti-1", EXPIRES_AT);

        InOrder order = inOrder(family, denylist);
        order.verify(family).revokePresented("refresh-value");
        order.verify(denylist).deny("jti-1", EXPIRES_AT);
    }

    /** Q-43 default: Redis down does not fail logout; the refresh revocation already committed. */
    @Test
    void redisOutageDoesNotFailLogout() {
        when(denylist.deny("jti-1", EXPIRES_AT)).thenThrow(new RedisConnectionFailureException("down"));

        assertThatCode(() -> logoutService.logout("refresh-value", "jti-1", EXPIRES_AT))
                .doesNotThrowAnyException();
    }
}
