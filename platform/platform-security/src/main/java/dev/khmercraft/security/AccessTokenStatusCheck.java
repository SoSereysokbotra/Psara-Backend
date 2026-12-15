package dev.khmercraft.security;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Optional service hook that judges a <em>cryptographically valid</em> access token against live
 * state the token cannot carry (SECURITY_ARCHITECTURE §2, §13; added in P1-T10). Declare it as a bean;
 * every bean is consulted, in order, after the signature and claims have been verified.
 *
 * <ul>
 *   <li>{@link Status#CURRENT}: the token stands.</li>
 *   <li>{@link Status#STALE}: the token predates a {@code token_version} bump (password change/reset,
 *       suspension; BR-53). The request continues anonymously, so public routes still work, and a route
 *       that needs a caller answers {@code 401 TOKEN_STALE} (AUTH-9).</li>
 *   <li>{@link Status#REVOKED}: the token was explicitly revoked (logout denylist). The request is
 *       treated like any unverifiable token: anonymous, {@code 401 INVALID_CREDENTIALS} where a caller
 *       is required.</li>
 * </ul>
 *
 * <p>Implementations must be fast and must not log the token.
 */
@FunctionalInterface
public interface AccessTokenStatusCheck {

    Status check(Jwt token);

    enum Status {
        CURRENT,
        STALE,
        REVOKED
    }
}
