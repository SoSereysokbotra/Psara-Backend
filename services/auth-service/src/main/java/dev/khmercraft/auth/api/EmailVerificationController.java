package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.EmailVerificationService;
import dev.khmercraft.auth.service.ResendCodeService;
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
 * {@code POST /auth/verify-email} on every documented prefix (spec §20.1, C-1). Returns the auth
 * success body plus both session cookies; failures are {@code 400 INVALID_CODE}.
 */
@RestController
@SecurityRequirements
@Tag(name = "Authentication", description = "Registration, verification, session and credential "
        + "flows (spec §20.1). Served on /auth, /api/auth and /api/v1/auth.")
@RequestMapping({"/auth", "/api/auth", "/api/v1/auth"})
public class EmailVerificationController {

    // TODO(decision): §19.6 fixes the auth-success shape but not the verify-email message text.
    // Default applied: "Email verified successfully". See open-questions Q-40.
    private static final String VERIFIED_MESSAGE = "Email verified successfully";

    // TODO(decision): §19.6 fixes the {message} shape but not the resend text. See open-questions Q-56.
    private static final String RESEND_MESSAGE =
            "If the account needs verification, a new code has been sent";

    private final EmailVerificationService emailVerificationService;
    private final ResendCodeService resendCodeService;
    private final SessionCookies sessionCookies;
    private final ClientIpResolver clientIpResolver;

    public EmailVerificationController(
            EmailVerificationService emailVerificationService,
            ResendCodeService resendCodeService,
            SessionCookies sessionCookies,
            ClientIpResolver clientIpResolver) {
        this.emailVerificationService = emailVerificationService;
        this.resendCodeService = resendCodeService;
        this.sessionCookies = sessionCookies;
        this.clientIpResolver = clientIpResolver;
    }

    @Operation(
            summary = "Verify the emailed code and start the session",
            description = "Public. Marks the account verified, starts the session (both cookies, "
                    + "JWT echoed as token and accessToken) and appends user.verified.v1. A code "
                    + "is spent after five attempts (AUTH-10). Errors: 400 INVALID_CODE, 422 "
                    + "VALIDATION_ERROR, 429 RATE_LIMITED.")
    @PostMapping("/verify-email")
    public ResponseEntity<AuthSuccessResponse> verify(
            @Valid @RequestBody VerifyEmailRequest request, HttpServletRequest httpRequest) {
        EmailVerificationService.Verified verified = emailVerificationService.verify(
                request, httpRequest.getHeader(HttpHeaders.USER_AGENT), httpRequest.getRemoteAddr());
        AuthSuccessResponse body = new AuthSuccessResponse(
                VERIFIED_MESSAGE,
                AuthSuccessResponse.AuthUser.of(verified.user()),
                verified.session().accessToken(),
                verified.session().accessToken());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, sessionCookies.headersFor(verified.session()).toArray(String[]::new))
                .body(body);
    }

    /** Always {@code 200 {message}}, identical for unknown and known addresses (spec §20.1). */
    @Operation(
            summary = "Resend the verification code",
            description = "Public. Always 200 {message}, byte-identical for unknown, already "
                    + "verified and known addresses, so it cannot be used for enumeration. A new "
                    + "code replaces any previous one. Errors: 422 VALIDATION_ERROR, 429 "
                    + "RATE_LIMITED.")
    @PostMapping("/resend-code")
    public ResponseEntity<MessageResponse> resend(
            @Valid @RequestBody ResendCodeRequest request, HttpServletRequest httpRequest) {
        resendCodeService.resend(request.email(), clientIpResolver.resolve(httpRequest));
        return ResponseEntity.ok(new MessageResponse(RESEND_MESSAGE));
    }
}
