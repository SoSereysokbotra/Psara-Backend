package dev.khmercraft.auth.api;

import dev.khmercraft.auth.domain.User;
import java.util.UUID;

/**
 * Public user projection for {@code GET /auth/me} and {@code PATCH /api/auth/me} (spec §19.6's auth
 * projection plus the profile fields §9 row 36 needs). It never carries the password hash, token
 * version or any internal counter (A-16).
 */
public record UserProfile(
        UUID id,
        String name,
        String email,
        String phone,
        String role,
        String status,
        boolean emailVerified,
        String locale,
        UUID avatarMediaId) {

    public static UserProfile of(User user) {
        return new UserProfile(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getPhone(),
                user.getRole().name(),
                user.getStatus().name(),
                user.isEmailVerified(),
                user.getLocale(),
                user.getAvatarMediaId());
    }
}
