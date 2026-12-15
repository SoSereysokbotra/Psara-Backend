package dev.khmercraft.auth.service;

import dev.khmercraft.auth.api.LoginRequest;
import dev.khmercraft.auth.domain.LoginLockout;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Login (spec §20.1, §19.3 BR-51, BR-53, AUTH-4/5/6). Finds the account by normalised email,
 * verifies the password in constant time, enforces the database-backed lockout, then starts the
 * session (§19.6 auth-success body).
 *
 * <p>Unknown emails still pay for one BCrypt comparison against a dummy hash, so response time does
 * not reveal whether an account exists. Failures commit the lockout counter, hence
 * {@code noRollbackFor}; nothing else is written before a rejection.
 */
@Service
public class LoginService {

    private static final String DUMMY_PASSWORD = "timing-equaliser-not-a-real-password";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final LoginLockout loginLockout;
    private final SessionService sessionService;
    private final RateLimiter rateLimiter;
    private final Clock clock;
    private final String dummyHash;

    public LoginService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            LoginLockout loginLockout,
            SessionService sessionService,
            RateLimiter rateLimiter,
            Clock clock) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.loginLockout = loginLockout;
        this.sessionService = sessionService;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode(DUMMY_PASSWORD);
    }

    @Transactional(noRollbackFor = PlatformException.class)
    public Authenticated login(LoginRequest request, String userAgent, String ip) {
        Instant now = clock.instant();
        enforceRateLimit(request.email(), ip, now);
        Optional<User> found = userRepository.findForLogin(request.email());
        if (found.isEmpty()) {
            passwordEncoder.matches(request.password(), dummyHash);
            throw invalidCredentials();
        }

        User user = found.get();
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            loginLockout.recordFailure(user, now);
            throw invalidCredentials();
        }
        if (loginLockout.isLocked(user, now)) {
            throw new PlatformException(
                    ErrorCode.ACCOUNT_LOCKED, "Account is locked. Try again later.");
        }
        if (request.expectedRole() != null && !request.expectedRole().equals(user.getRole().name())) {
            throw invalidCredentials();
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new PlatformException(ErrorCode.ACCOUNT_INACTIVE, "Account is not active");
        }
        if (!user.isEmailVerified()) {
            throw new PlatformException(ErrorCode.EMAIL_NOT_VERIFIED, "Email is not verified");
        }

        loginLockout.recordSuccess(user);
        SessionService.Session session = sessionService.start(user, userAgent, ip);
        return new Authenticated(user, session);
    }

    /**
     * Spec §8.6: login is limited to 5 requests per 15 minutes per IP + email. The database lockout
     * (BR-51) takes precedence: an account that is already locked answers {@code 423 ACCOUNT_LOCKED}
     * even when the request budget is spent, so AUTH-4 stays observable while the budget still stops
     * further guessing once the lock expires.
     */
    private void enforceRateLimit(String email, String ip, Instant now) {
        RateLimiter.Decision decision = rateLimiter.consume(
                RateLimiter.Group.LOGIN, RateLimiter.scope(ip, email));
        if (decision.allowed()) {
            return;
        }
        boolean locked = userRepository.findForLogin(email)
                .map(user -> loginLockout.isLocked(user, now))
                .orElse(false);
        if (!locked) {
            throw new RateLimitedException(decision.retryAfterSeconds());
        }
    }

    private static PlatformException invalidCredentials() {
        return new PlatformException(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password");
    }

    public record Authenticated(User user, SessionService.Session session) {
    }
}
