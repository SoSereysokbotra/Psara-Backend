package dev.khmercraft.auth.service;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * Logout (spec §9 row 3, §19.6, §20.1): revokes the presented refresh token's family and denylists
 * the presented access token's {@code jti} until it expires. Logout is public and idempotent: a
 * missing, unknown or already-revoked token is not an error, so the caller always gets {@code 200}
 * and cleared cookies.
 *
 * <p>The refresh revocation commits in its own local transaction first; the Redis write follows,
 * so a denylist failure can never roll back the revocation (A-6).
 */
@Service
public class LogoutService {

    private static final Logger log = LoggerFactory.getLogger(LogoutService.class);

    private final RefreshTokenFamily refreshTokenFamily;
    private final AccessTokenDenylist accessTokenDenylist;

    public LogoutService(RefreshTokenFamily refreshTokenFamily, AccessTokenDenylist accessTokenDenylist) {
        this.refreshTokenFamily = refreshTokenFamily;
        this.accessTokenDenylist = accessTokenDenylist;
    }

    /**
     * @param refreshToken the {@code khmercraft_refresh} cookie value, or {@code null}
     * @param accessTokenId the verified access token's {@code jti}, or {@code null} when the request
     *     carried no valid access token
     * @param accessTokenExpiresAt the verified access token's {@code exp}, or {@code null}
     */
    public void logout(String refreshToken, String accessTokenId, Instant accessTokenExpiresAt) {
        refreshTokenFamily.revokePresented(refreshToken);
        try {
            accessTokenDenylist.deny(accessTokenId, accessTokenExpiresAt);
        } catch (DataAccessException exception) {
            // TODO(decision): Redis unavailable during logout. Default applied: logout still succeeds
            // (refresh family already revoked, cookies cleared); the access token stays usable until
            // its own expiry, at most the 15-minute access TTL. See docs/decisions/open-questions.md Q-43.
            log.warn("Access-token denylist unavailable; logout completed without denylisting: {}",
                    exception.getClass().getSimpleName());
        }
    }
}
