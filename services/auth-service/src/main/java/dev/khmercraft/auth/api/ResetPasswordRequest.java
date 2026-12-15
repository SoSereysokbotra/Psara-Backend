package dev.khmercraft.auth.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /auth/reset-password} body {@code {token,password,confirmPassword}} (spec §20.1). The
 * new password follows the registration rule (BR-50); {@code confirmPassword} must match, checked in
 * the service like registration. Extra fields are rejected.
 */
public record ResetPasswordRequest(
        @NotBlank(message = "Reset token is required")
        @Size(max = 256, message = "Reset token is too long")
        String token,
        @NotBlank(message = "Password is required")
        @Size(min = 8, max = 72, message = "Password must be between 8 and 72 characters")
        @Pattern(
                regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*[0-9]).*$",
                message = "Password must contain a lowercase letter, an uppercase letter and a digit")
        String password,
        @NotBlank(message = "Password confirmation is required")
        String confirmPassword) {
}
