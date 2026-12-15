package dev.khmercraft.auth.api;

import java.util.UUID;

/**
 * Refresh success body (spec §20.1, §19.6): {@code 200 {message,user}} plus rotated cookies. The
 * tokens are never echoed in the body; the client keeps reading the cookies.
 */
public record RefreshResponse(String message, User user) {

    public record User(
            UUID id,
            String name,
            String email,
            String phone,
            String role,
            String status,
            boolean emailVerified) {

        public static User of(dev.khmercraft.auth.domain.User user) {
            return new User(
                    user.getId(),
                    user.getName(),
                    user.getEmail(),
                    user.getPhone(),
                    user.getRole().name(),
                    user.getStatus().name(),
                    user.isEmailVerified());
        }
    }
}
