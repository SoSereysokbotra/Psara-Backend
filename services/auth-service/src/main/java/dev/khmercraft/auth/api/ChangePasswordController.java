package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.ChangePasswordService;
import dev.khmercraft.auth.service.SessionService;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.security.RequireRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code PATCH /auth/change-password} on every documented prefix (spec §20.1, §5 route table:
 * {@code BUYER, SELLER}). Returns {@code 200 {message}}; the caller's session continues on freshly
 * issued cookies, every other session is revoked (§9 row 38).
 */
@RestController
@Tag(name = "Authentication", description = "Registration, verification, session and credential "
        + "flows (spec §20.1). Served on /auth, /api/auth and /api/v1/auth.")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping({"/auth", "/api/auth", "/api/v1/auth"})
public class ChangePasswordController {

    // TODO(decision): §20.1 fixes {message} but not the text. Default applied below. See Q-48.
    private static final String CHANGED_MESSAGE = "Password changed successfully";

    private final ChangePasswordService changePasswordService;
    private final SessionCookies sessionCookies;

    public ChangePasswordController(ChangePasswordService changePasswordService, SessionCookies sessionCookies) {
        this.changePasswordService = changePasswordService;
        this.sessionCookies = sessionCookies;
    }

    /**
     * TODO(decision): the body stays {@code {message}} (§20.1), so the continued session reaches the
     * caller only through the rotated cookies; a Bearer-only client must sign in again. See Q-48.
     */
    @Operation(
            summary = "Change the caller's password",
            description = "Requires a BUYER or SELLER session (ADMIN is 403 FORBIDDEN). Rejects the "
                    + "current password and the last three used ones (§9 row 38), records the "
                    + "outgoing hash, bumps the token version and revokes every other session; the "
                    + "caller continues on freshly rotated cookies (Q-48). Errors: 400 "
                    + "WRONG_PASSWORD, 401 TOKEN_STALE, 403 ACCOUNT_INACTIVE, 403 FORBIDDEN, 422 "
                    + "VALIDATION_ERROR.")
    @PatchMapping("/change-password")
    @RequireRole({"BUYER", "SELLER"})
    public ResponseEntity<MessageResponse> changePassword(
            CurrentUser caller, @Valid @RequestBody ChangePasswordRequest request, HttpServletRequest httpRequest) {
        SessionService.Session session = changePasswordService.change(
                caller,
                request.currentPassword(),
                request.newPassword(),
                request.confirmPassword(),
                httpRequest.getHeader(HttpHeaders.USER_AGENT),
                httpRequest.getRemoteAddr());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, sessionCookies.headersFor(session).toArray(String[]::new))
                .body(new MessageResponse(CHANGED_MESSAGE));
    }
}
