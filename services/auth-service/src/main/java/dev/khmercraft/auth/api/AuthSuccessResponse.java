package dev.khmercraft.auth.api;

import dev.khmercraft.auth.domain.User;
import java.util.UUID;

/**
 * Auth success body for login and verify-email (spec §19.6). The access token is returned under both
 * {@code token} and {@code accessToken} for legacy compatibility; the user projection never carries
 * the password hash or any internal field (A-16).
 */
public record AuthSuccessResponse(String message, AuthUser user, String token, String accessToken) {

    public record AuthUser(
            UUID id,
            String name,
            String email,
            String phone,
            String role,
            String status,
            boolean emailVerified) {

        public static AuthUser of(User user) {
            return new AuthUser(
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
