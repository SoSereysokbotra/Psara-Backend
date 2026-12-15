package dev.khmercraft.auth.service;

import dev.khmercraft.auth.api.RegisterSellerRequest;
import dev.khmercraft.auth.domain.LoginLockout;
import dev.khmercraft.auth.domain.StoreSlug;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Seller registration (spec §20.1, §9 row 6, AUTH-12). Creates a SELLER, or upgrades an active BUYER
 * who proves the password, and starts the session at once.
 *
 * <p>The store itself belongs to store-service (A-5, Q-26). This service only assigns its id and
 * publishes the seller intent in {@code user.registered.v1}, in the same transaction as the account;
 * store-service creates that store from P3.
 *
 * <p>The upgrade path is a password check on a public route, so it spends the same BR-51 lockout
 * budget as login. The counter must survive the rejection, hence {@code noRollbackFor}; nothing else
 * is written before one.
 */
@Service
public class SellerRegistrationService {

    private static final String USER_REGISTERED = "user.registered.v1";

    private final UserRepository userRepository;
    private final AccountCreator accountCreator;
    private final PasswordEncoder passwordEncoder;
    private final LoginLockout loginLockout;
    private final SessionService sessionService;
    private final RateLimiter rateLimiter;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final Outbox outbox;

    public SellerRegistrationService(
            UserRepository userRepository,
            AccountCreator accountCreator,
            PasswordEncoder passwordEncoder,
            LoginLockout loginLockout,
            SessionService sessionService,
            RateLimiter rateLimiter,
            IdGenerator idGenerator,
            Clock clock,
            Outbox outbox) {
        this.userRepository = userRepository;
        this.accountCreator = accountCreator;
        this.passwordEncoder = passwordEncoder;
        this.loginLockout = loginLockout;
        this.sessionService = sessionService;
        this.rateLimiter = rateLimiter;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.outbox = outbox;
    }

    /** Spec §8.6: shares the registration budget of 10 requests per hour per client IP. */
    @Transactional(noRollbackFor = PlatformException.class)
    public Registered register(RegisterSellerRequest request, String userAgent, String ip) {
        RateLimiter.Decision decision = rateLimiter.consume(
                RateLimiter.Group.REGISTRATION, RateLimiter.scope(ip, null));
        if (!decision.allowed()) {
            throw new RateLimitedException(decision.retryAfterSeconds());
        }
        if (!request.password().equals(request.confirmPassword())) {
            throw new PlatformException(
                    ErrorCode.VALIDATION_ERROR,
                    "Validation failed",
                    Map.of("confirmPassword", "Passwords do not match"));
        }

        // Locked read: two concurrent upgrades must not both succeed, nor lose a failed attempt.
        Optional<User> existing = userRepository.findForLogin(request.email());
        User seller = existing.isPresent()
                ? upgrade(existing.get(), request.password())
                : createSeller(request);

        SellerIntent intent = intent(request);
        // An upgraded buyer already published user.registered.v1, so this event has its own key.
        outbox.append(new OutboxMessage(
                "user",
                seller.getId(),
                USER_REGISTERED,
                new SellerRegistered(
                        seller.getId(),
                        seller.getEmail(),
                        seller.getName(),
                        seller.getRole().name(),
                        seller.getLocale(),
                        intent),
                "user:" + seller.getId() + ":seller-registered"));

        return new Registered(seller, sessionService.start(seller, userAgent, ip), intent);
    }

    private User createSeller(RegisterSellerRequest request) {
        User seller = accountCreator.create(
                request.name(), request.email(), request.password(), request.phone(), UserRole.SELLER);
        accountCreator.requestVerification(seller);
        return seller;
    }

    /**
     * Only an active BUYER can be upgraded; any other account keeps its email (409).
     *
     * <p>TODO(decision): §20.1 does not say what happens to the submitted name and phone, or to a
     * locked account. Defaults applied: the existing profile is kept, and a locked account answers
     * 423 exactly as login does. See docs/decisions/open-questions.md Q-58.
     */
    private User upgrade(User account, String password) {
        if (account.getRole() != UserRole.BUYER || account.getStatus() != UserStatus.ACTIVE) {
            throw AccountCreator.emailInUse();
        }
        Instant now = clock.instant();
        if (!passwordEncoder.matches(password, account.getPasswordHash())) {
            loginLockout.recordFailure(account, now);
            throw new PlatformException(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password");
        }
        if (loginLockout.isLocked(account, now)) {
            throw new PlatformException(ErrorCode.ACCOUNT_LOCKED, "Account is locked. Try again later.");
        }
        loginLockout.recordSuccess(account);
        account.upgradeToSeller();
        return account;
    }

    private SellerIntent intent(RegisterSellerRequest request) {
        UUID storeId = idGenerator.nextId();
        String description = request.description();
        return new SellerIntent(
                storeId,
                StoreSlug.of(request.storeName(), storeId),
                request.storeName(),
                request.category(),
                description == null || description.isEmpty() ? null : description);
    }

    public record Registered(User user, SessionService.Session session, SellerIntent store) {
    }

    /** What store-service needs to create the store; {@code storeId} is the id it must use (Q-58). */
    public record SellerIntent(UUID storeId, String slug, String storeName, String category, String description) {
    }

    /** §19.8 payload keys plus the additive {@code sellerIntent} (Q-26). */
    public record SellerRegistered(
            UUID userId, String email, String name, String role, String locale, SellerIntent sellerIntent) {
    }
}
