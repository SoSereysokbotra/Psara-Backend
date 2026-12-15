package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.EmailVerificationCode;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.VerificationCodes;
import dev.khmercraft.auth.repo.EmailVerificationCodeRepository;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code POST /auth/resend-code} (spec §20.1, §9 row 12, BR-54). Answers {@code 200} whether or not
 * the account exists — unknown and already-verified addresses get no code and no email, so the route
 * cannot be used to enumerate accounts. A resend issues a fresh six-digit code that replaces the
 * previous one (verification reads the newest row) and appends the {@code verify-email}
 * {@code email.requested.v1} event in the same transaction (A-14).
 *
 * <p>Legacy parity: resending has no cooldown of its own; the §8.6 password/resend rate limit
 * (5 per 15 minutes per IP + email) bounds abuse.
 */
@Service
public class ResendCodeService {

    private static final String EMAIL_REQUESTED = "email.requested.v1";
    private static final String VERIFY_EMAIL_TEMPLATE = "verify-email";
    // TODO(decision): the request has no locale and the users row defaults to "en" (§6.2). See Q-38.
    private static final String DEFAULT_LOCALE = "en";

    private final UserRepository userRepository;
    private final EmailVerificationCodeRepository verificationCodeRepository;
    private final IdGenerator idGenerator;
    private final RateLimiter rateLimiter;
    private final Clock clock;
    private final Outbox outbox;

    public ResendCodeService(
            UserRepository userRepository,
            EmailVerificationCodeRepository verificationCodeRepository,
            IdGenerator idGenerator,
            RateLimiter rateLimiter,
            Clock clock,
            Outbox outbox) {
        this.userRepository = userRepository;
        this.verificationCodeRepository = verificationCodeRepository;
        this.idGenerator = idGenerator;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
        this.outbox = outbox;
    }

    @Transactional
    public void resend(String rawEmail, String ip) {
        RateLimiter.Decision decision = rateLimiter.consume(
                RateLimiter.Group.PASSWORD, RateLimiter.scope(ip, rawEmail));
        if (!decision.allowed()) {
            throw new RateLimitedException(decision.retryAfterSeconds());
        }
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        userRepository.findByEmailIgnoreCase(email)
                .filter(user -> !user.isEmailVerified())
                .ifPresent(this::issueNewCode);
    }

    private void issueNewCode(User user) {
        UUID codeId = idGenerator.nextId();
        String code = VerificationCodes.generate();
        verificationCodeRepository.save(EmailVerificationCode.issue(
                codeId,
                user.getId(),
                VerificationCodes.hash(code),
                clock.instant().plus(VerificationCodes.TTL)));
        outbox.append(new OutboxMessage(
                "user",
                user.getId(),
                EMAIL_REQUESTED,
                new RegistrationService.EmailRequested(
                        VERIFY_EMAIL_TEMPLATE,
                        user.getEmail(),
                        DEFAULT_LOCALE,
                        Map.of(
                                "name", user.getName(),
                                "code", code,
                                "expiresInMinutes", VerificationCodes.TTL.toMinutes())),
                "user:" + user.getId() + ":email:verify:" + codeId));
    }
}
