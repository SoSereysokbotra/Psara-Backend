package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.EmailVerificationCode;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.domain.VerificationCodes;
import dev.khmercraft.auth.repo.EmailVerificationCodeRepository;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * The steps every password registration shares (BR-50, BR-54): insert the unverified account and
 * request its verification email. Always runs inside the caller's transaction, so the account, the
 * code and the events commit together (A-14).
 */
@Component
class AccountCreator {

    private static final String EMAIL_REQUESTED = "email.requested.v1";
    private static final String VERIFY_EMAIL_TEMPLATE = "verify-email";

    private final UserRepository userRepository;
    private final EmailVerificationCodeRepository verificationCodeRepository;
    private final PasswordEncoder passwordEncoder;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final Outbox outbox;

    AccountCreator(
            UserRepository userRepository,
            EmailVerificationCodeRepository verificationCodeRepository,
            PasswordEncoder passwordEncoder,
            IdGenerator idGenerator,
            Clock clock,
            Outbox outbox) {
        this.userRepository = userRepository;
        this.verificationCodeRepository = verificationCodeRepository;
        this.passwordEncoder = passwordEncoder;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.outbox = outbox;
    }

    User create(String name, String email, String password, String phone, UserRole role) {
        User user = User.newAccount(
                idGenerator.nextId(), name, email, passwordEncoder.encode(password), role, phone);
        try {
            // Flush now so a concurrent duplicate surfaces as 409 instead of a late 500.
            return userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // The failed insert already doomed the transaction. Saying so here keeps a caller that
            // commits on PlatformException from turning this 409 into a failed commit.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            throw emailInUse();
        }
    }

    void requestVerification(User user) {
        UUID userId = user.getId();
        Instant expiresAt = clock.instant().plus(VerificationCodes.TTL);
        String code = VerificationCodes.generate();
        verificationCodeRepository.save(
                EmailVerificationCode.issue(idGenerator.nextId(), userId, VerificationCodes.hash(code), expiresAt));

        // TODO(decision): §20.1 documents 503 EMAIL_NOT_CONFIGURED, while delivery is asynchronous
        // through notification-service (P1-T17). Default applied: always append the email request and
        // return 201. See open-questions Q-39.
        outbox.append(new OutboxMessage(
                "user",
                userId,
                EMAIL_REQUESTED,
                new RegistrationService.EmailRequested(
                        VERIFY_EMAIL_TEMPLATE,
                        user.getEmail(),
                        user.getLocale(),
                        Map.of("name", user.getName(), "code", code, "expiresInMinutes", VerificationCodes.TTL.toMinutes())),
                "user:" + userId + ":email:verify"));
    }

    static PlatformException emailInUse() {
        return new PlatformException(ErrorCode.EMAIL_IN_USE, "Email is already registered");
    }
}
