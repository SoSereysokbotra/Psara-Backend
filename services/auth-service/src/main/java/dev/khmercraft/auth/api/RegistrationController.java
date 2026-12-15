package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.RegistrationService;
import dev.khmercraft.auth.service.SellerRegistrationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Legacy and versioned registration prefixes share one handler (spec §20.1, C-1). */
@RestController
@SecurityRequirements
@Tag(name = "Authentication", description = "Registration, verification, session and credential "
        + "flows (spec §20.1). Served on /auth, /api/auth and /api/v1/auth.")
@RequestMapping({"/auth", "/api/auth", "/api/v1/auth"})
public class RegistrationController {

    // TODO(decision): §19.6 fixes the register-seller shape but not its message text. See Q-58.
    private static final String SELLER_MESSAGE = "Seller account created successfully";

    private final RegistrationService registrationService;
    private final SellerRegistrationService sellerRegistrationService;
    private final SessionCookies sessionCookies;
    private final ClientIpResolver clientIpResolver;

    public RegistrationController(
            RegistrationService registrationService,
            SellerRegistrationService sellerRegistrationService,
            SessionCookies sessionCookies,
            ClientIpResolver clientIpResolver) {
        this.registrationService = registrationService;
        this.sellerRegistrationService = sellerRegistrationService;
        this.sessionCookies = sessionCookies;
        this.clientIpResolver = clientIpResolver;
    }

    /** Returns {@code 201 {message,email}} and starts no session (§19.6); IP rate-limited (§8.6). */
    @Operation(
            summary = "Register a buyer account",
            description = "Public. Starts no session: the account must verify its email first "
                    + "(§19.6). Appends user.registered.v1 and email.requested.v1 in the same "
                    + "transaction. Errors: 409 EMAIL_IN_USE, 422 VALIDATION_ERROR (strict schema), "
                    + "429 RATE_LIMITED.")
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest request, HttpServletRequest httpRequest) {
        RegistrationService.Registered registered =
                registrationService.register(request, clientIpResolver.resolve(httpRequest));
        return new RegisterResponse(
                "Registration successful. Please check your email to verify your account.",
                registered.email());
    }

    /** Unlike buyer registration, the session starts immediately (§20.1, AUTH-12). */
    @Operation(
            summary = "Register a seller account",
            description = "Public. Creates a SELLER, or upgrades an active BUYER whose password "
                    + "matches, and starts the session (both cookies, JWT echoed as token and "
                    + "accessToken). store is the requested store: its id is final, its slug may gain "
                    + "a suffix when store-service creates the store (Q-26, Q-58). Appends "
                    + "user.registered.v1 with the seller intent; a new account also gets a "
                    + "verification email. Errors: 401 INVALID_CREDENTIALS (existing buyer, wrong "
                    + "password), 409 EMAIL_IN_USE, 422 VALIDATION_ERROR, 423 ACCOUNT_LOCKED, 429 "
                    + "RATE_LIMITED.")
    @ApiResponse(responseCode = "201", description = "Created", useReturnTypeSchema = true)
    @PostMapping("/register-seller")
    public ResponseEntity<RegisterSellerResponse> registerSeller(
            @Valid @RequestBody RegisterSellerRequest request, HttpServletRequest httpRequest) {
        SellerRegistrationService.Registered registered = sellerRegistrationService.register(
                request,
                httpRequest.getHeader(HttpHeaders.USER_AGENT),
                clientIpResolver.resolve(httpRequest));
        String accessToken = registered.session().accessToken();
        SellerRegistrationService.SellerIntent store = registered.store();
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(
                        HttpHeaders.SET_COOKIE,
                        sessionCookies.headersFor(registered.session()).toArray(String[]::new))
                .body(new RegisterSellerResponse(
                        SELLER_MESSAGE,
                        AuthSuccessResponse.AuthUser.of(registered.user()),
                        accessToken,
                        accessToken,
                        new RegisterSellerResponse.Store(store.storeId(), store.slug(), store.storeName())));
    }

    public record RegisterResponse(String message, String email) {
    }
}
