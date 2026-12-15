package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.LoginService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /auth/login} on every documented prefix (spec §20.1, C-1). Returns the §19.6 auth
 * success body — the access token under both {@code token} and {@code accessToken} — plus both
 * session cookies.
 */
@RestController
@SecurityRequirements
@Tag(name = "Authentication", description = "Registration, verification, session and credential "
        + "flows (spec §20.1). Served on /auth, /api/auth and /api/v1/auth.")
@RequestMapping({"/auth", "/api/auth", "/api/v1/auth"})
public class LoginController {

    /** §19.6 pins this exact string for login. */
    private static final String LOGIN_MESSAGE = "Signed in successfully";

    private final LoginService loginService;
    private final SessionCookies sessionCookies;
    private final ClientIpResolver clientIpResolver;

    public LoginController(
            LoginService loginService, SessionCookies sessionCookies, ClientIpResolver clientIpResolver) {
        this.loginService = loginService;
        this.sessionCookies = sessionCookies;
        this.clientIpResolver = clientIpResolver;
    }

    @Operation(
            summary = "Sign in",
            description = "Public. Returns the §19.6 auth success body (the JWT under both token "
                    + "and accessToken) plus the khmercraft_access and khmercraft_refresh cookies. "
                    + "Failed passwords follow BR-51: the fifth consecutive failure locks the "
                    + "account and answers 423 even with the correct password. Errors: 401 "
                    + "INVALID_CREDENTIALS (incl. expectedRole mismatch, AUTH-6), 403 "
                    + "ACCOUNT_INACTIVE, 403 EMAIL_NOT_VERIFIED, 422 VALIDATION_ERROR, 423 "
                    + "ACCOUNT_LOCKED, 429 RATE_LIMITED.")
    @PostMapping("/login")
    public ResponseEntity<AuthSuccessResponse> login(
            @Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        LoginService.Authenticated authenticated = loginService.login(
                request,
                httpRequest.getHeader(HttpHeaders.USER_AGENT),
                clientIpResolver.resolve(httpRequest));
        AuthSuccessResponse body = new AuthSuccessResponse(
                LOGIN_MESSAGE,
                AuthSuccessResponse.AuthUser.of(authenticated.user()),
                authenticated.session().accessToken(),
                authenticated.session().accessToken());
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.SET_COOKIE,
                        sessionCookies.headersFor(authenticated.session()).toArray(String[]::new))
                .body(body);
    }
}
