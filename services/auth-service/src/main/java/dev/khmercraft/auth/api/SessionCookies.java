package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.SessionService;
import dev.khmercraft.security.TokenClaims;
import java.time.Duration;
import java.util.List;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Builds the two documented session cookies (spec §19.6): httpOnly, {@code Path=/}, {@code Lax} in
 * development and {@code Strict} plus {@code Secure} in production. Cookie names come from the
 * shared {@link TokenClaims} contract and are never renamed.
 */
@Component
public class SessionCookies {

    private static final String PRODUCTION_PROFILE = "prod";

    private final Environment environment;

    public SessionCookies(Environment environment) {
        this.environment = environment;
    }

    public List<String> headersFor(SessionService.Session session) {
        boolean production = environment.matchesProfiles(PRODUCTION_PROFILE);
        return List.of(
                cookie(TokenClaims.ACCESS_TOKEN_COOKIE, session.accessToken(), session.accessTtl(), production)
                        .toString(),
                cookie(TokenClaims.REFRESH_TOKEN_COOKIE, session.refreshToken(), session.refreshTtl(), production)
                        .toString());
    }

    /**
     * Logout: both cookies with an empty value and {@code Max-Age=0}, carrying the same path and
     * attributes as when they were set, so every browser deletes them.
     */
    public List<String> clearedHeaders() {
        boolean production = environment.matchesProfiles(PRODUCTION_PROFILE);
        return List.of(
                cookie(TokenClaims.ACCESS_TOKEN_COOKIE, "", Duration.ZERO, production).toString(),
                cookie(TokenClaims.REFRESH_TOKEN_COOKIE, "", Duration.ZERO, production).toString());
    }

    private static ResponseCookie cookie(String name, String value, Duration maxAge, boolean production) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(production)
                .path("/")
                .sameSite(production ? "Strict" : "Lax")
                .maxAge(maxAge)
                .build();
    }
}
