package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Users for other services (§20.17): one user's contact details, a batch of them, and the counts and owner search
 * the admin back office composes (P12-T12).
 */
@Service
public class UserDirectory {

    /** §20.17: a batch holds at most 100 ids. */
    public static final int MAX_BATCH = 100;

    /** The legacy admin search widens to at most 200 matching accounts. */
    public static final int MAX_MATCHES = 200;

    private final UserRepository users;

    public UserDirectory(UserRepository users) {
        this.users = users;
    }

    /** Account counts for the admin overview; {@code since} starts "this month". */
    public record UserStats(long sellerAccounts, long sellersSince, long suspendedSellers, long buyerAccounts,
            long buyersSince) {
    }

    /** {@code 404 USER_NOT_FOUND} for an unknown id. */
    @Transactional(readOnly = true)
    public User find(UUID id) {
        return users.findById(id).orElseThrow(() -> new PlatformException(ErrorCode.USER_NOT_FOUND, "User not found"));
    }

    /** Unknown ids are left out; more than {@link #MAX_BATCH} ids is {@code 400}. */
    @Transactional(readOnly = true)
    public List<User> findAll(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        if (ids.size() > MAX_BATCH) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "At most " + MAX_BATCH + " ids");
        }
        return users.findAllById(ids.stream().distinct().toList());
    }

    @Transactional(readOnly = true)
    public UserStats stats(Instant since) {
        return new UserStats(users.countByRole(UserRole.SELLER),
                users.countByRoleAndCreatedAtGreaterThanEqual(UserRole.SELLER, since),
                users.countByRoleAndStatus(UserRole.SELLER, UserStatus.SUSPENDED),
                users.countByRole(UserRole.BUYER),
                users.countByRoleAndCreatedAtGreaterThanEqual(UserRole.BUYER, since));
    }

    /** Ids of accounts whose name or email contains {@code text}, newest first; a blank text matches nothing. */
    @Transactional(readOnly = true)
    public List<UUID> matching(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String literal = text.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return users.findIdsMatching("%" + literal + "%", PageRequest.of(0, MAX_MATCHES));
    }
}
