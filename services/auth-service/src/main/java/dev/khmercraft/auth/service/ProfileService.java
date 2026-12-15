package dev.khmercraft.auth.service;

import dev.khmercraft.auth.api.ProfileUpdateRequest;
import dev.khmercraft.auth.api.UserProfile;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.security.CurrentUser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Buyer/seller profile (spec §9 row 36, §20.1 {@code GET /auth/me}, §20.16 {@code PATCH /api/auth/me}).
 *
 * <p>Email is not editable here: a change needs re-verification and is out of v1 scope. The update
 * locks the account row, re-checks the token version (AUTH-9, BR-53) and appends
 * {@code user.profile.updated.v1} with the list of changed field names in the same transaction.
 */
@Service
public class ProfileService {

    private static final String PROFILE_UPDATED = "user.profile.updated.v1";

    private final UserRepository userRepository;
    private final Outbox outbox;

    public ProfileService(UserRepository userRepository, Outbox outbox) {
        this.userRepository = userRepository;
        this.outbox = outbox;
    }

    @Transactional(readOnly = true)
    public UserProfile me(CurrentUser caller) {
        return UserProfile.of(requireUser(caller.id()));
    }

    @Transactional
    public UserProfile update(CurrentUser caller, ProfileUpdateRequest request) {
        User user = userRepository.findForUpdateById(caller.id())
                .orElseThrow(() -> new PlatformException(ErrorCode.INVALID_CREDENTIALS, "Authentication required"));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new PlatformException(ErrorCode.ACCOUNT_INACTIVE, "Account is not active");
        }
        if (caller.tokenVersion() != user.getTokenVersion()) {
            throw new PlatformException(ErrorCode.TOKEN_STALE, "Session is no longer valid; please sign in again");
        }

        List<String> changed = new ArrayList<>();
        if (request.name() != null) {
            String name = request.name().trim();
            requireLength(name, 2, 100, "name", "Name must be between 2 and 100 characters");
            if (!name.equals(user.getName())) {
                user.rename(name);
                changed.add("name");
            }
        }
        if (request.phone() != null) {
            String phone = normalizeOptional(request.phone());
            if (phone != null) {
                requireLength(phone, 8, 30, "phone", "Phone must be between 8 and 30 characters");
            }
            if (!Objects.equals(phone, user.getPhone())) {
                user.changePhone(phone);
                changed.add("phone");
            }
        }
        if (request.locale() != null && !request.locale().equals(user.getLocale())) {
            user.changeLocale(request.locale());
            changed.add("locale");
        }
        if (request.avatarMediaId() != null && !request.avatarMediaId().equals(user.getAvatarMediaId())) {
            user.changeAvatarMediaId(request.avatarMediaId());
            changed.add("avatarMediaId");
        }

        if (!changed.isEmpty()) {
            outbox.append(new OutboxMessage(
                    "user",
                    user.getId(),
                    PROFILE_UPDATED,
                    new ProfileUpdated(user.getId(), List.copyOf(changed)),
                    null));
        }
        return UserProfile.of(user);
    }

    private User requireUser(UUID id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new PlatformException(ErrorCode.INVALID_CREDENTIALS, "Authentication required"));
    }

    private static String normalizeOptional(String raw) {
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void requireLength(String value, int min, int max, String field, String message) {
        if (value.length() < min || value.length() > max) {
            Map<String, String> details = new LinkedHashMap<>();
            details.put(field, message);
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Validation failed", details);
        }
    }

    /** §19.8 payload keys: {@code userId, changed[]}. */
    public record ProfileUpdated(UUID userId, List<String> changed) {
    }
}
