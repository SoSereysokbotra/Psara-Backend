package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.LogoutService;
import dev.khmercraft.security.TokenClaims;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /auth/logout} on every documented prefix (spec §20.1, C-1). Public and idempotent:
 * revokes the presented refresh cookie's family, denylists the presented access token (Bearer header
 * or {@code khmercraft_access} cookie, already verified by the platform filter) and always answers
 * {@code 200 {message}} with both cookies cleared. An absent or unverifiable access token simply has
 * nothing to denylist.
 */
@RestController
@SecurityRequirements
@Tag(name = "Authentication", description = "Registration, verification, session and credential "
        + "flows (spec §20.1). Served on /auth, /api/auth and /api/v1/auth.")
@RequestMapping({"/auth", "/api/auth", "/api/v1/auth"})
public class LogoutController {

    // TODO(decision): §19.6/§20.1 fix the logout shape {message} but not the message text.
    // Default applied: "Logged out successfully". See open-questions Q-42.
    private static final String LOGOUT_MESSAGE = "Logged out successfully";

    private final LogoutService logoutService;
    private final SessionCookies sessionCookies;

    public LogoutController(LogoutService logoutService, SessionCookies sessionCookies) {
        this.logoutService = logoutService;
        this.sessionCookies = sessionCookies;
    }

    @Operation(
            summary = "Sign out",
            description = "Public and idempotent. Revokes the presented refresh cookie's whole "
                    + "family, denylists the presented access token's jti and always answers 200 "
                    + "{message} with both cookies cleared. Missing or unverifiable credentials are "
                    + "not an error. No documented error response.")
    @PostMapping("/logout")
    public ResponseEntity<MessageResponse> logout(
            @CookieValue(name = TokenClaims.REFRESH_TOKEN_COOKIE, required = false) String refreshToken,
            @AuthenticationPrincipal Jwt accessToken) {
        String accessTokenId = accessToken == null ? null : accessToken.getId();
        Instant accessTokenExpiresAt = accessToken == null ? null : accessToken.getExpiresAt();
        logoutService.logout(refreshToken, accessTokenId, accessTokenExpiresAt);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, sessionCookies.clearedHeaders().toArray(String[]::new))
                .body(new MessageResponse(LOGOUT_MESSAGE));
    }
}
