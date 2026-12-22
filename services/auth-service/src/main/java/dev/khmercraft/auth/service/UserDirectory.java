package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One user's contact details for another service (§20.17 {@code GET /internal/users/{id}}). */
@Service
public class UserDirectory {

    private final UserRepository users;

    public UserDirectory(UserRepository users) {
        this.users = users;
    }

    /** {@code 404 USER_NOT_FOUND} for an unknown id. */
    @Transactional(readOnly = true)
    public User find(UUID id) {
        return users.findById(id).orElseThrow(() -> new PlatformException(ErrorCode.USER_NOT_FOUND, "User not found"));
    }
}
