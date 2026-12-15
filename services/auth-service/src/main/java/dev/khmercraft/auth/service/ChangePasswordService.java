package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.repo.PasswordResetTokenRepository;
import dev.khmercraft.auth.repo.RefreshTokenRepository;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.security.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Change password (spec §9 row 38, §19.5, §20.1, BR-50, BR-53, AUTH-9).
 *
 * <p>Order of checks: confirmation and "differs from current" (422) → account row locked → status and
 * {@code token_version} of the caller's token ({@code 403 ACCOUNT_INACTIVE}, {@code 401 TOKEN_STALE})
 * → current password ({@code 400 WRONG_PASSWORD}) → reuse of the current or 3 previous passwords (422).
 *
 * <p>On success the outgoing hash goes to the history, the new hash is stored and
 * {@code token_version} bumped, outstanding reset tokens are spent (§8.5), <b>every</b> refresh token
 * is revoked, and a fresh session is started for the caller — "revoke all other sessions, keep the
 * current one alive" — then {@code user.password.changed.v1} is appended.
 */
@Service
public class ChangePasswordService {

    private static final String PASSWORD_CHANGED = "user.password.changed.v1";

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordResetTokenRepository resetTokenRepository;
    private final PasswordReusePolicy reusePolicy;
    private final PasswordEncoder passwordEncoder;
    private final SessionService sessionService;
    private final Outbox outbox;
    private final Clock clock;

    public ChangePasswordService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordResetTokenRepository resetTokenRepository,
            PasswordReusePolicy reusePolicy,
            PasswordEncoder passwordEncoder,
            SessionService sessionService,
            Outbox outbox,
            Clock clock) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.resetTokenRepository = resetTokenRepository;
        this.reusePolicy = reusePolicy;
        this.passwordEncoder = passwordEncoder;
        this.sessionService = sessionService;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    public SessionService.Session change(
            CurrentUser caller,
            String currentPassword,
            String newPassword,
            String confirmPassword,
            String userAgent,
            String ip) {
        if (!newPassword.equals(confirmPassword)) {
            throw validationError("confirmPassword", "Passwords do not match");
        }
        if (newPassword.equals(currentPassword)) {
            throw validationError("newPassword", "New password must differ from the current password");
        }

        User user = userRepository.findForUpdateById(caller.id())
                .orElseThrow(() -> new PlatformException(ErrorCode.INVALID_CREDENTIALS, "Authentication required"));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new PlatformException(ErrorCode.ACCOUNT_INACTIVE, "Account is not active");
        }
        // BR-53 / AUTH-9: a token minted before the last password change or suspension is stale. The
        // per-request AuthAccessTokenStatusCheck (P1-T10) already rejects it; this re-check under the
        // row lock closes the window between that check and a concurrent change.
        if (caller.tokenVersion() != user.getTokenVersion()) {
            throw new PlatformException(ErrorCode.TOKEN_STALE, "Session is no longer valid; please sign in again");
        }
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new PlatformException(ErrorCode.WRONG_PASSWORD, "Current password is incorrect");
        }
        if (reusePolicy.isRecentlyUsed(user, newPassword)) {
            throw validationError("newPassword", "New password must not match any of your recent passwords");
        }

        Instant now = clock.instant();
        reusePolicy.rememberOutgoing(user, now);
        user.changePassword(passwordEncoder.encode(newPassword));
        resetTokenRepository.markAllUnusedAsUsed(user.getId(), now);
        refreshTokenRepository.revokeAllForUser(user.getId(), now);
        SessionService.Session session = sessionService.start(user, userAgent, ip);

        outbox.append(new OutboxMessage(
                "user",
                user.getId(),
                PASSWORD_CHANGED,
                new PasswordResetService.PasswordChanged(user.getId(), user.getEmail()),
                "user:" + user.getId() + ":password-changed:v" + user.getTokenVersion()));
        return session;
    }

    private static PlatformException validationError(String field, String message) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put(field, message);
        return new PlatformException(ErrorCode.VALIDATION_ERROR, "Validation failed", details);
    }
}
