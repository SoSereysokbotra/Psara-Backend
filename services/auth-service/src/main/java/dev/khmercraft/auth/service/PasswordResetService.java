package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.PasswordResetToken;
import dev.khmercraft.auth.domain.RefreshToken;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.repo.PasswordResetTokenRepository;
import dev.khmercraft.auth.repo.RefreshTokenRepository;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Forgot and reset password (spec §9 rows 4/5/9/10, §8.1, §8.5, BR-53, BR-55, AUTH-9, AUTH-11).
 *
 * <p><b>Forgot</b> answers identically whether or not the account exists: a known email gets a
 * hashed, single-use, 30-minute token and an {@code email.requested.v1} ({@code password-reset})
 * through the outbox; an unknown email gets nothing. Both paths are padded to the same minimum
 * duration so response time does not reveal which one ran.
 *
 * <p><b>Reset</b> spends the token under a row lock, stores the new BCrypt hash, bumps
 * {@code token_version} (live access tokens become stale), revokes every refresh token of the user
 * across all families, spends the user's other outstanding reset tokens and publishes
 * {@code user.password.changed.v1}. It starts no session: the user signs in again.
 */
@Service
public class PasswordResetService {

    private static final String EMAIL_REQUESTED = "email.requested.v1";
    private static final String PASSWORD_CHANGED = "user.password.changed.v1";
    private static final String PASSWORD_RESET_TEMPLATE = "password-reset";
    // TODO(decision): users has no locale column until T12. Default applied: "en". See open-questions Q-38.
    private static final String DEFAULT_LOCALE = "en";
    // TODO(decision): the legacy reset link shape is not in §19–§23. Default applied:
    // <WEB_URL>/reset-password?token=<token> (the Angular route is /reset-password, §5). See Q-46.
    private static final String RESET_PATH = "/reset-password?token=";

    /**
     * AUTH-11 timing floor: both forgot-password paths take at least this long. The known-email path
     * is two inserts (well under this), so the floor dominates and the paths are indistinguishable.
     */
    static final Duration FORGOT_PASSWORD_MIN_DURATION = Duration.ofMillis(250);

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository resetTokenRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordReusePolicy reusePolicy;
    private final PasswordEncoder passwordEncoder;
    private final IdGenerator idGenerator;
    private final RateLimiter rateLimiter;
    private final Clock clock;
    private final Outbox outbox;
    private final TransactionTemplate transactionTemplate;
    private final Duration tokenTtl;
    private final String webBaseUrl;

    public PasswordResetService(
            UserRepository userRepository,
            PasswordResetTokenRepository resetTokenRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordReusePolicy reusePolicy,
            PasswordEncoder passwordEncoder,
            IdGenerator idGenerator,
            RateLimiter rateLimiter,
            Clock clock,
            Outbox outbox,
            TransactionTemplate transactionTemplate,
            @Value("${khmercraft.security.reset-token-ttl}") Duration tokenTtl,
            @Value("${khmercraft.web.base-url}") URI webBaseUrl) {
        if (tokenTtl.isNegative() || tokenTtl.isZero()) {
            throw new IllegalArgumentException("khmercraft.security.reset-token-ttl must be positive");
        }
        this.userRepository = userRepository;
        this.resetTokenRepository = resetTokenRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.reusePolicy = reusePolicy;
        this.passwordEncoder = passwordEncoder;
        this.idGenerator = idGenerator;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
        this.outbox = outbox;
        this.transactionTemplate = transactionTemplate;
        this.tokenTtl = tokenTtl;
        this.webBaseUrl = stripTrailingSlash(webBaseUrl.toString());
    }

    /**
     * Issues a reset token when the account exists; otherwise does nothing. Never reveals which
     * (AUTH-11). The transaction commits before the timing floor is applied.
     */
    public void requestReset(String email, String ip) {
        enforceRateLimit(ip, email);
        long startedAt = System.nanoTime();
        try {
            transactionTemplate.executeWithoutResult(status -> issueIfAccountExists(email));
        } finally {
            padTo(startedAt, FORGOT_PASSWORD_MIN_DURATION);
        }
    }

    private void issueIfAccountExists(String rawEmail) {
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        Optional<User> found = userRepository.findByEmailIgnoreCase(email);
        if (found.isEmpty()) {
            return;
        }
        User user = found.get();
        String tokenValue = RefreshToken.newTokenValue();
        UUID tokenId = idGenerator.nextId();
        resetTokenRepository.save(PasswordResetToken.issue(
                tokenId, user.getId(), RefreshToken.hash(tokenValue), clock.instant().plus(tokenTtl)));

        // TODO(decision): §20.1 lists 503 EMAIL_NOT_CONFIGURED; delivery is asynchronous through
        // notification-service (P1-T17). Default applied: always append the request. See Q-39.
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("name", user.getName());
        variables.put("resetUrl", webBaseUrl + RESET_PATH + URLEncoder.encode(tokenValue, StandardCharsets.UTF_8));
        variables.put("expiresInMinutes", tokenTtl.toMinutes());
        outbox.append(new OutboxMessage(
                "user",
                user.getId(),
                EMAIL_REQUESTED,
                new RegistrationService.EmailRequested(
                        PASSWORD_RESET_TEMPLATE, user.getEmail(), DEFAULT_LOCALE, variables),
                "user:" + user.getId() + ":email:password-reset:" + tokenId));
    }

    @Transactional
    public void reset(String presentedToken, String newPassword, String confirmPassword, String ip) {
        // Reset carries no email, so this group is keyed by the client address alone (Q-57).
        enforceRateLimit(ip, null);
        if (!newPassword.equals(confirmPassword)) {
            throw validationError("confirmPassword", "Passwords do not match");
        }
        PasswordResetToken token = resetTokenRepository
                .findForUpdateByTokenHash(RefreshToken.hash(presentedToken))
                .orElseThrow(PasswordResetService::invalidResetToken);
        Instant now = clock.instant();
        if (token.isUsed() || token.isExpired(now)) {
            throw invalidResetToken();
        }
        User user = userRepository.findById(token.getUserId())
                .orElseThrow(PasswordResetService::invalidResetToken);

        token.markUsed(now);
        // TODO(decision): the reuse rule is specified for change-password (§9 row 38) only. Default
        // applied: reset does not enforce it but records the outgoing hash so later changes do. See Q-47.
        reusePolicy.rememberOutgoing(user, now);
        user.changePassword(passwordEncoder.encode(newPassword));
        resetTokenRepository.markAllUnusedAsUsed(user.getId(), now);
        refreshTokenRepository.revokeAllForUser(user.getId(), now);

        outbox.append(new OutboxMessage(
                "user",
                user.getId(),
                PASSWORD_CHANGED,
                new PasswordChanged(user.getId(), user.getEmail()),
                "user:" + user.getId() + ":password-changed:" + token.getId()));
    }

    /** Spec §8.6: password reset/resend is limited to 5 requests per 15 minutes per IP + email. */
    private void enforceRateLimit(String ip, String email) {
        RateLimiter.Decision decision = rateLimiter.consume(
                RateLimiter.Group.PASSWORD, RateLimiter.scope(ip, email));
        if (!decision.allowed()) {
            throw new RateLimitedException(decision.retryAfterSeconds());
        }
    }

    private static void padTo(long startedAtNanos, Duration minimum) {
        long remainingNanos = minimum.toNanos() - (System.nanoTime() - startedAtNanos);
        if (remainingNanos <= 0) {
            return;
        }
        try {
            Thread.sleep(Duration.ofNanos(remainingNanos));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static String stripTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static PlatformException invalidResetToken() {
        return new PlatformException(ErrorCode.INVALID_RESET_TOKEN, "Invalid or expired reset token");
    }

    private static PlatformException validationError(String field, String message) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put(field, message);
        return new PlatformException(ErrorCode.VALIDATION_ERROR, "Validation failed", details);
    }

    /** §19.8 payload keys: {@code userId, email}. */
    public record PasswordChanged(UUID userId, String email) {
    }
}
