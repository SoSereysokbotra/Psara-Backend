package dev.khmercraft.auth.service;

import dev.khmercraft.auth.api.RegisterRequest;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Buyer registration (spec §20.1, §19.3 BR-50/BR-54, §19.8). Creates the unverified BUYER, issues
 * the hashed verification code and appends both events in the same transaction (A-14). No session is
 * started here: {@code verify-email} does that.
 */
@Service
public class RegistrationService {

    private static final String USER_REGISTERED = "user.registered.v1";

    // TODO(decision): no registration request field supplies a locale (§19.5) and users has no locale
    // column yet. Default applied: "en", the documented template default. See open-questions Q-38.
    private static final String DEFAULT_LOCALE = "en";

    private final UserRepository userRepository;
    private final AccountCreator accountCreator;
    private final RateLimiter rateLimiter;
    private final Outbox outbox;

    public RegistrationService(
            UserRepository userRepository,
            AccountCreator accountCreator,
            RateLimiter rateLimiter,
            Outbox outbox) {
        this.userRepository = userRepository;
        this.accountCreator = accountCreator;
        this.rateLimiter = rateLimiter;
        this.outbox = outbox;
    }

    /** Spec §8.6: registration is limited to 10 requests per hour per client IP. */
    @Transactional
    public Registered register(RegisterRequest request, String ip) {
        RateLimiter.Decision decision = rateLimiter.consume(
                RateLimiter.Group.REGISTRATION, RateLimiter.scope(ip, null));
        if (!decision.allowed()) {
            throw new RateLimitedException(decision.retryAfterSeconds());
        }
        String name = normalizeName(request.name());
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String phone = normalizePhone(request.phone());
        if (!request.password().equals(request.confirmPassword())) {
            throw validationError("confirmPassword", "Passwords do not match");
        }
        if (userRepository.findByEmailIgnoreCase(email).isPresent()) {
            throw AccountCreator.emailInUse();
        }

        User user = accountCreator.create(name, email, request.password(), phone, UserRole.BUYER);
        outbox.append(new OutboxMessage(
                "user",
                user.getId(),
                USER_REGISTERED,
                new UserRegistered(
                        user.getId(), user.getEmail(), user.getName(), user.getRole().name(), DEFAULT_LOCALE),
                "user:" + user.getId() + ":registered"));
        accountCreator.requestVerification(user);

        return new Registered(user.getEmail());
    }

    private static String normalizeName(String raw) {
        String trimmed = raw.trim();
        if (trimmed.length() < 2 || trimmed.length() > 100) {
            throw validationError("name", "Name must be between 2 and 100 characters");
        }
        return trimmed;
    }

    private static String normalizePhone(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static PlatformException validationError(String field, String message) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put(field, message);
        return new PlatformException(ErrorCode.VALIDATION_ERROR, "Validation failed", details);
    }

    public record Registered(String email) {
    }

    /** §19.8 payload keys: {@code userId, email, name, role, locale}. */
    public record UserRegistered(UUID userId, String email, String name, String role, String locale) {
    }

    /** §19.8 payload keys: {@code template, to, locale, variables}. */
    public record EmailRequested(String template, String to, String locale, Map<String, Object> variables) {
    }
}
