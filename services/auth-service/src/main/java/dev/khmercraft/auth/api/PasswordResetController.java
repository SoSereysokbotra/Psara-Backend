package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.PasswordResetService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /auth/forgot-password} and {@code POST /auth/reset-password} on every documented
 * prefix (spec §20.1, C-1). Both are public.
 */
@RestController
@SecurityRequirements
@Tag(name = "Authentication", description = "Registration, verification, session and credential "
        + "flows (spec §20.1). Served on /auth, /api/auth and /api/v1/auth.")
@RequestMapping({"/auth", "/api/auth", "/api/v1/auth"})
public class PasswordResetController {

    // TODO(decision): §20.1 fixes {message} but not the texts. Defaults applied below. See Q-46.
    private static final String FORGOT_MESSAGE =
            "If an account exists for that email, a password reset link has been sent";
    private static final String RESET_MESSAGE = "Password reset successfully";

    private final PasswordResetService passwordResetService;
    private final ClientIpResolver clientIpResolver;

    public PasswordResetController(
            PasswordResetService passwordResetService, ClientIpResolver clientIpResolver) {
        this.passwordResetService = passwordResetService;
        this.clientIpResolver = clientIpResolver;
    }

    /**
     * Always {@code 200 {message}}, identical for known and unknown emails (AUTH-11).
     *
     * <p>TODO(decision): §20.1 (and the {@code /api/v1} row) say {@code 200}; §22.2 AUTH-11 and §9
     * say {@code 202}. Default applied: {@code 200}, the documented legacy contract (A-3). The dev-only
     * {@code resetToken} echo is not reproduced (A-16). See Q-44, Q-45.
     */
    @Operation(
            summary = "Request a password reset link",
            description = "Public. Always 200 {message}: the same body is returned for known and "
                    + "unknown addresses and the response is padded to a fixed floor so timing does "
                    + "not reveal existence (AUTH-11, Q-44). No resetToken is echoed (A-16). Errors: "
                    + "422 VALIDATION_ERROR, 429 RATE_LIMITED.")
    @PostMapping("/forgot-password")
    public ResponseEntity<MessageResponse> forgotPassword(
            @Valid @RequestBody ForgotPasswordRequest request, HttpServletRequest httpRequest) {
        passwordResetService.requestReset(request.email(), clientIpResolver.resolve(httpRequest));
        return ResponseEntity.ok(new MessageResponse(FORGOT_MESSAGE));
    }

    /** {@code 200 {message}}; unknown, used or expired token is {@code 400 INVALID_RESET_TOKEN}. */
    @Operation(
            summary = "Reset the password with an emailed token",
            description = "Public. Spends the single-use token, bumps users.token_version (so "
                    + "earlier access tokens answer 401 TOKEN_STALE), revokes every refresh family "
                    + "and appends user.password.changed.v1. Returns 200 {message} and no session. "
                    + "Errors: 400 INVALID_RESET_TOKEN, 422 VALIDATION_ERROR, 429 RATE_LIMITED.")
    @PostMapping("/reset-password")
    public ResponseEntity<MessageResponse> resetPassword(
            @Valid @RequestBody ResetPasswordRequest request, HttpServletRequest httpRequest) {
        passwordResetService.reset(
                request.token(),
                request.password(),
                request.confirmPassword(),
                clientIpResolver.resolve(httpRequest));
        return ResponseEntity.ok(new MessageResponse(RESET_MESSAGE));
    }
}
