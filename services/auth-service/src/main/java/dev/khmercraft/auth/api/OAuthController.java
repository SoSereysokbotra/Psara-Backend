package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.OAuthService;
import dev.khmercraft.auth.service.SessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Google and Telegram sign-in on every documented prefix (spec §20.1, §8.4). Start endpoints either
 * redirect to the provider or answer {@code 503 OAUTH_NOT_CONFIGURED}; callbacks either set the
 * normal session cookies and redirect to the web app, or redirect to
 * {@code /login?oauthError=<provider>} on any failure.
 */
@RestController
@SecurityRequirements
@Tag(name = "Authentication", description = "Registration, verification, session and credential "
        + "flows (spec §20.1). Served on /auth, /api/auth and /api/v1/auth.")
@RequestMapping({"/auth", "/api/auth", "/api/v1/auth"})
public class OAuthController {

    private static final Logger log = LoggerFactory.getLogger(OAuthController.class);

    private final OAuthService oAuthService;
    private final SessionCookies sessionCookies;

    public OAuthController(OAuthService oAuthService, SessionCookies sessionCookies) {
        this.oAuthService = oAuthService;
        this.sessionCookies = sessionCookies;
    }

    @Operation(
            summary = "Start Google sign-in",
            description = "Public. 302 to Google with a signed, expiring state and the same-origin "
                    + "returnUrl (default /). Errors: 503 OAUTH_NOT_CONFIGURED when Google "
                    + "credentials are absent.")
    @ApiResponse(responseCode = "302", description = "Redirect")
    @GetMapping("/google")
    public ResponseEntity<Void> google(@RequestParam(required = false) String returnUrl) {
        return redirect(oAuthService.googleAuthorizationUrl(returnUrl), null);
    }

    @Operation(
            summary = "Google OAuth callback",
            description = "Public. On success 302 to the web app with both session cookies; on any "
                    + "failure 302 to /login?oauthError=google without cookies (never a 4xx/5xx "
                    + "body). A tampered, expired or cross-provider state is rejected.")
    @ApiResponse(responseCode = "302", description = "Redirect")
    @GetMapping("/google/callback")
    public ResponseEntity<Void> googleCallback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @Parameter(hidden = true)
                    @RequestHeader(value = HttpHeaders.USER_AGENT, required = false)
                    String userAgent,
            HttpServletRequest request) {
        try {
            OAuthService.Completed completed = oAuthService.completeGoogle(
                    code, state, userAgent, request.getRemoteAddr());
            return redirect(completed.redirectUrl(), completed.session());
        } catch (RuntimeException exception) {
            log.warn("Google OAuth callback failed: {}", exception.getMessage());
            log.debug("Google OAuth callback failure", exception);
            return redirect(oAuthService.loginErrorUrl("google"), null);
        }
    }

    @Operation(
            summary = "Start Telegram sign-in",
            description = "Public. 302 to Telegram with a signed, expiring state. Errors: 503 "
                    + "OAUTH_NOT_CONFIGURED when Telegram credentials are absent.")
    @ApiResponse(responseCode = "302", description = "Redirect")
    @GetMapping("/telegram")
    public ResponseEntity<Void> telegram(@RequestParam(required = false) String returnUrl) {
        return redirect(oAuthService.telegramAuthorizationUrl(returnUrl), null);
    }

    @Operation(
            summary = "Telegram OAuth callback",
            description = "Public. Accepts an OIDC id_token or code, verifies it against the "
                    + "provider JWKS (cached 1 h, one cache-busting refetch on failure) and 302s to "
                    + "the web app with both session cookies; any failure 302s to "
                    + "/login?oauthError=telegram without cookies.")
    @ApiResponse(responseCode = "302", description = "Redirect")
    @GetMapping("/telegram/callback")
    public ResponseEntity<Void> telegramCallback(
            @RequestParam(name = "id_token", required = false) String idToken,
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @Parameter(hidden = true)
                    @RequestHeader(value = HttpHeaders.USER_AGENT, required = false)
                    String userAgent,
            HttpServletRequest request) {
        try {
            OAuthService.Completed completed = oAuthService.completeTelegram(
                    idToken, code, state, userAgent, request.getRemoteAddr());
            return redirect(completed.redirectUrl(), completed.session());
        } catch (RuntimeException exception) {
            log.warn("Telegram OAuth callback failed: {}", exception.getMessage());
            log.debug("Telegram OAuth callback failure", exception);
            return redirect(oAuthService.loginErrorUrl("telegram"), null);
        }
    }

    private ResponseEntity<Void> redirect(String location, SessionService.Session session) {
        ResponseEntity.BodyBuilder response =
                ResponseEntity.status(302).location(URI.create(location));
        if (session != null) {
            response.header(HttpHeaders.SET_COOKIE, sessionCookies.headersFor(session).toArray(String[]::new));
        }
        return response.build();
    }
}
