package dev.khmercraft.auth.api;

/** {@code {user: {...}}} envelope used by both profile endpoints (spec §20.1, §20.16). */
public record UserResponse(UserProfile user) {
}
