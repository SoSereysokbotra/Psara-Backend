package dev.khmercraft.auth.service;

import dev.khmercraft.auth.api.VerifyEmailRequest;
import dev.khmercraft.auth.domain.EmailVerificationCode;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.domain.VerificationCodes;
import dev.khmercraft.auth.repo.EmailVerificationCodeRepository;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Email verification (spec §20.1, §19.3 BR-54, AUTH-10). Verifies the latest code for the account,
 * burns it after five failed attempts or one success, marks the email verified, appends
 * {@code user.verified.v1} and starts the session the Angular flow expects (§19.6).
 *
 * <p>Failures are deliberately indistinguishable — unknown email, inactive account, no code,
 * expired or used code, wrong code and an exhausted code all answer {@code 400 INVALID_CODE} — so
 * the endpoint cannot be used to enumerate accounts (A-11 intent, AUTH-11 precedent). The
 * transaction commits the attempt counter even when the code is rejected, hence
 * {@code noRollbackFor}; nothing else is written before a rejection.
 */
@Service
public class EmailVerificationService {

    private static final String USER_VERIFIED = "user.verified.v1";

    private final UserRepository userRepository;
    private final EmailVerificationCodeRepository verificationCodeRepository;
    private final SessionService sessionService;
    private final Outbox outbox;
    private final Clock clock;

    public EmailVerificationService(
            UserRepository userRepository,
            EmailVerificationCodeRepository verificationCodeRepository,
            SessionService sessionService,
            Outbox outbox,
            Clock clock) {
        this.userRepository = userRepository;
        this.verificationCodeRepository = verificationCodeRepository;
        this.sessionService = sessionService;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(noRollbackFor = PlatformException.class)
    public Verified verify(VerifyEmailRequest request, String userAgent, String ip) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        // Locked read: a concurrent suspension is either seen here or waits; it is never overwritten.
        User user = userRepository.findForLogin(email).orElseThrow(EmailVerificationService::invalidCode);
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw invalidCode();
        }

        // Pinned read: concurrent attempts on the same code are serialised, so the budget is exact.
        EmailVerificationCode code = verificationCodeRepository
                .findFirstByUserIdOrderByCreatedAtDesc(user.getId())
                .orElseThrow(EmailVerificationService::invalidCode);

        Instant now = clock.instant();
        if (code.isExpiredAt(now) || code.isExhausted()) {
            throw invalidCode();
        }
        if (!VerificationCodes.matches(request.code(), code.getCodeHash())) {
            code.recordFailedAttempt();
            throw invalidCode();
        }

        code.consume(now);
        user.markEmailVerified();
        outbox.append(new OutboxMessage(
                "user",
                user.getId(),
                USER_VERIFIED,
                new UserVerified(user.getId(), user.getEmail()),
                "user:" + user.getId() + ":verified"));

        SessionService.Session session = sessionService.start(user, userAgent, ip);
        return new Verified(user, session);
    }

    private static PlatformException invalidCode() {
        return new PlatformException(ErrorCode.INVALID_CODE, "Invalid or expired verification code");
    }

    public record Verified(User user, SessionService.Session session) {
    }

    /** §19.8 payload keys: {@code userId, email}. */
    public record UserVerified(UUID userId, String email) {
    }
}
