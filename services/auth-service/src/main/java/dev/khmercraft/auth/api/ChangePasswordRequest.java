package dev.khmercraft.auth.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * {@code PATCH /auth/change-password} body {@code {currentPassword,newPassword,confirmPassword}}
 * (spec §20.1). The new password follows BR-50; "differs from current" (§19.5) and the confirmation
 * match are checked in the service. Extra fields are rejected.
 */
public record ChangePasswordRequest(
        @NotBlank(message = "Current password is required")
        @Size(max = 72, message = "Current password must be at most 72 characters")
        String currentPassword,
        @NotBlank(message = "New password is required")
        @Size(min = 8, max = 72, message = "Password must be between 8 and 72 characters")
        @Pattern(
                regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*[0-9]).*$",
                message = "Password must contain a lowercase letter, an uppercase letter and a digit")
        String newPassword,
        @NotBlank(message = "Password confirmation is required")
        String confirmPassword) {
}
