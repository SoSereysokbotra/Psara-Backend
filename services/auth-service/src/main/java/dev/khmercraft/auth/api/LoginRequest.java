package dev.khmercraft.auth.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Login body (spec §20.1, §19.5): normalised email, the password, and an optional
 * {@code expectedRole}. A role mismatch is reported as {@code 401 INVALID_CREDENTIALS}, never as a
 * role disclosure (AUTH-6).
 */
public record LoginRequest(
        @NotBlank(message = "Email is required")
        @Size(max = 254, message = "Email must be at most 254 characters")
        @Email(message = "Email must be a valid address")
        @JsonDeserialize(using = NormalizedEmailDeserializer.class)
        String email,
        @NotBlank(message = "Password is required")
        @Size(max = 200, message = "Password must be at most 200 characters")
        String password,
        @Pattern(regexp = "BUYER|SELLER|ADMIN", message = "Expected role must be BUYER, SELLER or ADMIN")
        String expectedRole) {
}
