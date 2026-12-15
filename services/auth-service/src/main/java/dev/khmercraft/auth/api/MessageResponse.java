package dev.khmercraft.auth.api;

/**
 * The {@code 200 {message}} body shared by logout, forgot-password and reset-password (spec §19.6,
 * §20.1).
 */
public record MessageResponse(String message) {
}
