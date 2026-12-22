package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.repo.RefreshTokenRepository;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.audit.AdminAction;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.security.web.RequestOrigins;
import jakarta.persistence.criteria.Predicate;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin user management (spec §9 row 60, §20.13): a searchable, paged user list and a status change
 * that suspends or reactivates an account.
 *
 * <p>Suspension and reactivation both bump {@code token_version} and revoke every refresh family, so
 * live access tokens fail on the next request (BR-53, ADMIN-1). Suspension publishes
 * {@code user.suspended.v1} {@code {userId,reason,byUserId}} (§19.8). §19.8 defines no reactivation
 * event, so none is invented (Q-54). Every actual change also appends {@code admin.action.performed.v1} in the same
 * transaction, which admin-service stores as the {@code admin_audit_log} row of §9 row 60 (Q-124).
 */
@Service
public class AdminUserService {

    static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 100;

    private static final String USER_SUSPENDED = "user.suspended.v1";
    private static final String ADMIN_ACTION_PERFORMED = "admin.action.performed.v1";

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final Outbox outbox;
    private final Clock clock;

    public AdminUserService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            Outbox outbox,
            Clock clock) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.outbox = outbox;
        this.clock = clock;
    }

    /**
     * 1-based {@code page}, {@code limit} 1–100 (default 20), newest accounts first. {@code search}
     * matches name or email case-insensitively with LIKE metacharacters escaped.
     */
    @Transactional(readOnly = true)
    public Page<User> list(String search, UserRole role, UserStatus status, int page, int limit) {
        if (page < 1) {
            throw invalid("page", "Page must be at least 1");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw invalid("limit", "Limit must be between 1 and " + MAX_LIMIT);
        }

        Specification<User> specification = (root, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (search != null && !search.isBlank()) {
                String pattern = likePattern(search.trim());
                predicates.add(builder.or(
                        builder.like(builder.lower(root.get("name")), pattern, '\\'),
                        builder.like(builder.lower(root.get("email")), pattern, '\\')));
            }
            if (role != null) {
                predicates.add(builder.equal(root.get("role"), role));
            }
            if (status != null) {
                predicates.add(builder.equal(root.get("status"), status));
            }
            return builder.and(predicates.toArray(new Predicate[0]));
        };

        Pageable pageable = PageRequest.of(
                page - 1,
                limit,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        return userRepository.findAll(specification, pageable);
    }

    /** Suspends or reactivates an account; a repeat of the current status changes nothing. */
    @Transactional
    public User changeStatus(CurrentUser actor, UUID userId, UserStatus status, String reason) {
        User user = userRepository.findForUpdateById(userId)
                .orElseThrow(() -> new PlatformException(ErrorCode.USER_NOT_FOUND, "User not found"));
        if (user.getStatus() == status) {
            return user;
        }

        UserStatus before = user.getStatus();
        user.changeStatus(status);
        user.bumpTokenVersion();
        refreshTokenRepository.revokeAllForUser(userId, clock.instant());

        if (status == UserStatus.SUSPENDED) {
            outbox.append(new OutboxMessage(
                    "user",
                    user.getId(),
                    USER_SUSPENDED,
                    new UserSuspended(user.getId(), normalizeOptional(reason), actor.id()),
                    "user:" + user.getId() + ":suspended:" + user.getTokenVersion()));
        }
        outbox.append(OutboxMessage.of("admin-action", actor.id(), ADMIN_ACTION_PERFORMED, AdminAction.of(
                actor.id(),
                status == UserStatus.SUSPENDED ? "USER_SUSPENDED" : "USER_REACTIVATED",
                "user",
                user.getId(),
                Map.of("status", before.name()),
                Map.of("status", status.name()),
                normalizeOptional(reason),
                RequestOrigins.current())));
        return user;
    }

    private static String likePattern(String search) {
        String escaped = search.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }

    private static String normalizeOptional(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static PlatformException invalid(String field, String message) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put(field, message);
        return new PlatformException(ErrorCode.VALIDATION_ERROR, "Validation failed", details);
    }

    /** §19.8 payload keys: {@code userId, reason, byUserId}. */
    public record UserSuspended(UUID userId, String reason, UUID byUserId) {
    }
}
