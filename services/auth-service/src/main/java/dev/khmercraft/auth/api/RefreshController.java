package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.RefreshService;
import dev.khmercraft.security.TokenClaims;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /auth/refresh} on every documented prefix (spec §20.1, C-1). Reads the refresh cookie,
 * rotates both cookies and returns {@code 200 {message,user}} without a token in the body. Any
 * unknown, expired or reused token is {@code 401 INVALID_REFRESH_TOKEN}; reuse also revokes the
 * family (AUTH-7, AUTH-8).
 */
@RestController
@SecurityRequirements
@Tag(name = "Authentication", description = "Registration, verification, session and credential "
        + "flows (spec §20.1). Served on /auth, /api/auth and /api/v1/auth.")
@RequestMapping({"/auth", "/api/auth", "/api/v1/auth"})
public class RefreshController {

    // TODO(decision): §20.1 fixes the refresh shape {message,user} but not the message text.
    // Default applied: "Session refreshed". See open-questions Q-41.
    private static final String REFRESH_MESSAGE = "Session refreshed";

    private final RefreshService refreshService;
    private final SessionCookies sessionCookies;

    public RefreshController(RefreshService refreshService, SessionCookies sessionCookies) {
        this.refreshService = refreshService;
        this.sessionCookies = sessionCookies;
    }

    @Operation(
            summary = "Rotate the session from the refresh cookie",
            description = "Reads the khmercraft_refresh cookie, rotates both cookies and returns "
                    + "200 {message,user} with no token in the body (§20.1). Presenting an already "
                    + "rotated token is treated as theft: the whole token family is revoked "
                    + "(AUTH-7, AUTH-8). Errors: 401 INVALID_REFRESH_TOKEN (missing, unknown, "
                    + "expired, reused or inactive account).")
    @PostMapping("/refresh")
    public ResponseEntity<RefreshResponse> refresh(
            @CookieValue(name = TokenClaims.REFRESH_TOKEN_COOKIE, required = false) String refreshToken,
            HttpServletRequest httpRequest) {
        RefreshService.Refreshed refreshed = refreshService.refresh(
                refreshToken, httpRequest.getHeader(HttpHeaders.USER_AGENT), httpRequest.getRemoteAddr());
        RefreshResponse body = new RefreshResponse(
                REFRESH_MESSAGE, RefreshResponse.User.of(refreshed.user()));
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.SET_COOKIE,
                        sessionCookies.headersFor(refreshed.session()).toArray(String[]::new))
                .body(body);
    }
}
